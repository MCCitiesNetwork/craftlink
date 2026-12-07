<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Repository\MappingRepository;
use MinecraftCitiesNetwork\craftlink\Service\GroupSync;

/**
 * api/craftlink/players/groups and players/groups-batch: a game server reports players' LuckPerms
 * groups. See contract/v1.
 */
class Players extends AbstractServerController
{
	public function actionPostGroups()
	{
		$report = ['uuid' => $this->filter('uuid', 'str'), 'groups' => $this->request->get('groups'), 'tracks' => $this->request->get('tracks')];
		if ($this->request->exists('name'))
		{
			$report['name'] = $this->filter('name', 'str');
		}

		$code = $this->applyReport($report);
		return $code === null ? $this->apiSuccess() : $this->codeError($code);
	}

	/**
	 * Applies each player's report on its own, so one refused or failing player holds up no one. The
	 * reply has a result per player, in order: the code the single call would refuse it with, or null.
	 */
	public function actionPostGroupsBatch()
	{
		$players = $this->request->get('players');
		if (!$this->isBatch($players) || array_filter($players, fn($player) => !is_array($player)))
		{
			return $this->invalidBatch();
		}

		$results = [];
		foreach ($players AS $report)
		{
			try
			{
				$code = $this->applyReport($report);
			}
			catch (\Exception $e)
			{
				\XF::logException($e, false, 'CraftLink: could not store a player\'s groups: ');
				$code = 'craftlink_report_failed';
			}
			$results[] = ['uuid' => is_string($report['uuid'] ?? null) ? $report['uuid'] : '', 'code' => $code];
		}

		return $this->apiResult(['results' => $results]);
	}

	/**
	 * Checks one player's report and stores it. Returns null when it was stored, else the code of why not.
	 *
	 * @param array $report uuid, groups and tracks, and name when the server knows it, as the server sent them
	 */
	protected function applyReport(array $report): ?string
	{
		$uuid = is_string($report['uuid'] ?? null) ? MinecraftId::uuid($report['uuid']) : null;
		if ($uuid === null)
		{
			return 'craftlink_invalid_uuid';
		}
		$name = null;
		if (array_key_exists('name', $report))
		{
			$name = is_string($report['name']) ? MinecraftId::name($report['name']) : null;
			if ($name === null)
			{
				return 'craftlink_invalid_name';
			}
		}
		$groups = $report['groups'] ?? null;
		$tracks = $report['tracks'] ?? null;
		if (!$this->isNameList($groups) || !$this->isNameList($tracks))
		{
			return 'craftlink_invalid_groups';
		}

		/** @var LinkRepository $links */
		$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		$link = $links->findByUuid($uuid);
		if (!$link)
		{
			return 'craftlink_not_linked';
		}

		/** @var GroupSync $sync */
		$sync = $this->service('MinecraftCitiesNetwork\craftlink:GroupSync');
		$sync->applyReport($link, $groups, $tracks, $name);
		return null;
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
