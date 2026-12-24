<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use XF\Mvc\ParameterBag;
use XF\Pub\Controller\AbstractController;

/** punishments/ and punishments/player/<uuid>/: every punishment, and one player's. */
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

	public static function getActivityDetails(array $activities)
	{
		return \XF::phrase('mcn_craftlink_viewing_punishments');
	}

	protected function getPunishmentRepo(): PunishmentRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
	}
}
