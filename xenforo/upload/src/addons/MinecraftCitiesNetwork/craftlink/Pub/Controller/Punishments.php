<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\ControllerPlugin\PunishmentChangePlugin;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use XF\Mvc\ParameterBag;
use XF\Pub\Controller\AbstractController;

/** punishments/: every punishment, one player's, lifting and changing one, and the log of that. */
class Punishments extends AbstractController
{
	public const PER_PAGE = 25;

	protected function preDispatchController($action, ParameterBag $params)
	{
		if (!\XF::visitor()->canViewCraftLinkPunishments())
		{
			throw $this->exception($this->noPermission());
		}
	}

	public function actionIndex()
	{
		$page = $this->filterPage();
		$filters = array_filter($this->filter(['name' => 'str', 'type' => 'str', 'state' => 'str']), fn($value) => $value !== '');

		$punishments = $this->getPunishmentRepo();
		$finder = $punishments->applyFilters($punishments->findForList(), $filters);
		$total = $finder->total();
		$this->assertValidPage($page, self::PER_PAGE, $total, 'punishments');

		return $this->view('MinecraftCitiesNetwork\craftlink:Punishments\Index', 'mcn_craftlink_punishments', [
			'punishments' => $finder->limitByPage($page, self::PER_PAGE)->fetch(),
			'filters' => $filters,
			'types' => PunishmentRepository::TYPES,
			'states' => PunishmentRepository::STATES,
			'page' => $page,
			'perPage' => self::PER_PAGE,
			'total' => $total,
		]);
	}

	public function actionPlayer(ParameterBag $params)
	{
		$uuid = MinecraftId::uuid((string) $params->minecraft_uuid);
		$finder = $this->getPunishmentRepo()->findForList()->where('minecraft_uuid', (string) $uuid);
		$total = $finder->total();
		if (!$total)
		{
			return $this->notFound();
		}

		$page = $this->filterPage();
		$this->assertValidPage($page, self::PER_PAGE, $total, 'punishments/player', ['minecraft_uuid' => $uuid]);

		/** @var Punishment $latest */
		$latest = $finder->fetchOne();
		/** @var LinkRepository $links */
		$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		$link = $links->findByUuid($uuid);
		// The newest punishment may have come without a name that an older one has.
		$named = $latest->minecraft_name === '' && !$link
			? (clone $finder)->where('minecraft_name', '<>', '')->fetchOne()
			: null;

		return $this->view('MinecraftCitiesNetwork\craftlink:Punishments\Player', 'mcn_craftlink_punishment_player', [
			'latest' => $latest,
			'name' => ($named ?: $latest)->getPlayerName(),
			'link' => $link,
			'punishments' => $finder->limitByPage($page, self::PER_PAGE)->fetch(),
			'page' => $page,
			'perPage' => self::PER_PAGE,
			'total' => $total,
		]);
	}

	public function actionLift(ParameterBag $params)
	{
		$punishment = $this->assertPunishment($params);
		if (!$punishment->canLift())
		{
			return $this->noPermission();
		}
		if ($this->isPost())
		{
			$this->getActionRepo()->request(\XF::visitor(), $punishment, 'lift', []);
			return $this->asked($punishment);
		}
		$this->assertNotBlocked($punishment);

		return $this->view('MinecraftCitiesNetwork\craftlink:Punishments\Lift', 'mcn_craftlink_punishment_lift', [
			'punishment' => $punishment,
			'redirect' => $this->getDynamicRedirect($this->playerPage($punishment)),
		]);
	}

	public function actionChange(ParameterBag $params)
	{
		$punishment = $this->assertPunishment($params);
		if (!$punishment->canChangeReason() && !$punishment->canChangeEnd())
		{
			return $this->noPermission();
		}
		if ($this->isPost())
		{
			/** @var PunishmentChangePlugin $change */
			$change = $this->plugin('MinecraftCitiesNetwork\craftlink:PunishmentChangePlugin');
			$this->getActionRepo()->request(\XF::visitor(), $punishment, 'change', $change->input($punishment));
			return $this->asked($punishment);
		}
		$this->assertNotBlocked($punishment);

		return $this->view('MinecraftCitiesNetwork\craftlink:Punishments\Change', 'mcn_craftlink_punishment_change', [
			'punishment' => $punishment,
			'redirect' => $this->getDynamicRedirect($this->playerPage($punishment)),
		]);
	}

	/** What staff asked game servers to do, for those who may see staff names. */
	public function actionLog()
	{
		if (!\XF::visitor()->canViewCraftLinkPunishmentStaff())
		{
			return $this->noPermission();
		}

		$page = $this->filterPage();
		$finder = $this->getActionRepo()->findForLog();
		$total = $finder->total();
		$this->assertValidPage($page, self::PER_PAGE, $total, 'punishments/log');

		return $this->view('MinecraftCitiesNetwork\craftlink:Punishments\Log', 'mcn_craftlink_punishment_log', [
			'actions' => $finder->limitByPage($page, self::PER_PAGE)->fetch(),
			'types' => PunishmentRepository::TYPES,
			'page' => $page,
			'perPage' => self::PER_PAGE,
			'total' => $total,
		]);
	}

	protected function assertPunishment(ParameterBag $params): Punishment
	{
		/** @var Punishment|null $punishment */
		$punishment = $this->em()->find('MinecraftCitiesNetwork\craftlink:Punishment', (int) $params->punishment_id);
		if (!$punishment)
		{
			throw $this->exception($this->notFound());
		}
		return $punishment;
	}

	/** Says at once what would be refused anyway, such as when no game server can do it. */
	protected function assertNotBlocked(Punishment $punishment): void
	{
		$problem = $this->getActionRepo()->blocked(\XF::visitor(), $punishment);
		if ($problem !== null)
		{
			throw $this->exception($this->error(\XF::phrase($problem)));
		}
	}

	protected function asked(Punishment $punishment)
	{
		return $this->redirect($this->getDynamicRedirect($this->playerPage($punishment)), \XF::phrase('mcn_craftlink_action_asked'));
	}

	protected function playerPage(Punishment $punishment): string
	{
		return $this->buildLink('punishments/player', $punishment);
	}

	protected function getActionRepo(): ActionRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
	}

	public static function getActivityDetails(array $activities)
	{
		return \XF::phrase('mcn_craftlink_viewing_punishments');
	}

	protected function getPunishmentRepo(): PunishmentRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
	}
}
