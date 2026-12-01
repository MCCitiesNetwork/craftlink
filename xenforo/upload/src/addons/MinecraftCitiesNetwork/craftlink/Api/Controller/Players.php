<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Service\GroupSync;
use XF\Api\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** api/craftlink/players/groups: a game server reports a player's LuckPerms groups. See contract/v1. */
class Players extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertApiScope('craftlink:server');
	}

	// See CraftLink::assertViewingPermissions: game servers must get through on private or closed boards.
	public function assertViewingPermissions($action)
	{
	}

	public function assertBoardActive($action)
	{
	}

	public function actionPostGroups()
	{
		$uuid = MinecraftId::uuid($this->filter('uuid', 'str'));
		if ($uuid === null)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_uuid'), 'craftlink_invalid_uuid', null, 400);
		}

		$name = null;
		if ($this->request->exists('name'))
		{
			$name = MinecraftId::name($this->filter('name', 'str'));
			if ($name === null)
			{
				return $this->apiError(\XF::phrase('mcn_craftlink_invalid_name'), 'craftlink_invalid_name', null, 400);
			}
		}

		$groups = $this->request->get('groups');
		$tracks = $this->request->get('tracks');
		if (!$this->isNameList($groups) || !$this->isNameList($tracks))
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_groups'), 'craftlink_invalid_groups', null, 400);
		}

		/** @var Link|null $link */
		$link = $this->em()->findOne('MinecraftCitiesNetwork\craftlink:Link', ['minecraft_uuid' => $uuid], ['User']);
		if (!$link)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_not_linked_api'), 'craftlink_not_linked', null, 404);
		}

		/** @var GroupSync $sync */
		$sync = $this->service('MinecraftCitiesNetwork\craftlink:GroupSync');
		$sync->applyReport($link, $groups, $tracks, $name);

		return $this->apiSuccess();
	}

	protected function isNameList($value): bool
	{
		if (!is_array($value) || array_values($value) !== $value)
		{
			return false;
		}
		foreach ($value AS $item)
		{
			if (!is_string($item) || strlen($item) > 64)
			{
				return false;
			}
		}
		return true;
	}
}
