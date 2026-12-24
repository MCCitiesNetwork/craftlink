<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use XF\Mvc\ParameterBag;

/**
 * Loads the member's Minecraft link with the member, so the profile and hover card show it without
 * another query. Adds members/minecraft-resync, for those who can edit the member, and
 * members/punishments, the profile's Punishments tab.
 */
class MemberController extends XFCP_MemberController
{
	protected function assertViewableUser($userId, array $extraWith = [], $basicProfileOnly = false)
	{
		$extraWith[] = 'CraftLink';
		return parent::assertViewableUser($userId, $extraWith, $basicProfileOnly);
	}

	/** The member's punishments, for themselves and those who may open the portal. */
	public function actionPunishments(ParameterBag $params)
	{
		$user = $this->assertViewableUser($params->user_id, [], true);
		if (!$user->canViewCraftLinkHistory())
		{
			return $this->noPermission();
		}

		/** @var PunishmentRepository $punishments */
		$punishments = $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		$finder = $punishments->findForList()->where('minecraft_uuid', $user->CraftLink->minecraft_uuid);
		$total = $finder->total();
		if (!$total)
		{
			return $this->message(\XF::phrase('mcn_craftlink_no_punishments'));
		}
		$page = $this->filterPage($params->page);
		$perPage = 25;
		$this->assertValidPage($page, $perPage, $total, 'members/punishments', $user);

		return $this->view('MinecraftCitiesNetwork\craftlink:Member\Punishments', 'mcn_craftlink_punishment_member', [
			'user' => $user,
			'punishments' => $finder->limitByPage($page, $perPage)->fetch(),
			'page' => $page,
			'perPage' => $perPage,
			'total' => $total,
		]);
	}

	/** Asks the game servers to report a member's groups again, after a confirmation. */
	public function actionMinecraftResync(ParameterBag $params)
	{
		$user = $this->assertViewableUser($params->user_id);
		if (!$user->canResyncCraftLink())
		{
			return $this->noPermission();
		}
		$link = $user->CraftLink;

		if (!$this->isPost())
		{
			return $this->view('MinecraftCitiesNetwork\craftlink:Member\Resync', 'mcn_craftlink_resync_member', [
				'user' => $user,
				'link' => $link,
			]);
		}

		/** @var JobRepository $jobs */
		$jobs = $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
		$jobs->queueResync($link->minecraft_uuid, $link->minecraft_name);

		return $this->redirect($this->buildLink('members', $user), \XF::phrase('mcn_craftlink_resync_queued'));
	}
}
