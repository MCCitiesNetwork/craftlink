<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Repository\MappingRepository;
use MinecraftCitiesNetwork\craftlink\Service\GroupSync;

/** api/craftlink/players/groups: a game server reports a player's LuckPerms groups. See contract/v1. */
class Players extends AbstractServerController
{
	public function actionPostGroups()
	{
		$uuid = $this->assertUuidInput();
		$name = $this->request->exists('name') ? $this->assertNameInput() : null;

		$groups = $this->request->get('groups');
		$tracks = $this->request->get('tracks');
		if (!$this->isNameList($groups) || !$this->isNameList($tracks))
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_groups'), 'craftlink_invalid_groups', null, 400);
		}

		/** @var LinkRepository $links */
		$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		$link = $links->findByUuid($uuid);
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
			if (!is_string($item) || strlen($item) > MappingRepository::MAX_NAME_LENGTH)
			{
				return false;
			}
		}
		return true;
	}
}
