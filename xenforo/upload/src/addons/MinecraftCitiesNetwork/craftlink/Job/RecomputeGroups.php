<?php

namespace MinecraftCitiesNetwork\craftlink\Job;

use MinecraftCitiesNetwork\craftlink\Service\GroupSync;
use XF\Job\AbstractJob;

/**
 * Re-applies forum groups to every linked member from their stored report, after the mappings changed.
 * Works in batches: one query each for the users and their reports, and the mappings once.
 */
class RecomputeGroups extends AbstractJob
{
	public const BATCH_SIZE = 200;

	protected $defaultData = [
		'last_user_id' => 0,
	];

	public function run($maxRunTime)
	{
		$start = microtime(true);
		/** @var GroupSync $sync */
		$sync = $this->app->service('MinecraftCitiesNetwork\craftlink:GroupSync');

		do
		{
			$userIds = $this->app->db()->fetchAllColumn(
				'SELECT user_id FROM xf_mcn_craftlink_link WHERE user_id > ? ORDER BY user_id LIMIT ' . self::BATCH_SIZE,
				$this->data['last_user_id']
			);
			if (!$userIds)
			{
				return $this->complete();
			}

			$users = $this->app->finder('XF:User')->where('user_id', $userIds)->fetch();
			$rows = $sync->storedRows($userIds);
			foreach ($users AS $userId => $user)
			{
				$sync->syncStored($user, $rows[$userId] ?? null);
			}
			$this->data['last_user_id'] = (int) end($userIds);
		}
		while (microtime(true) - $start < $maxRunTime);

		return $this->resume();
	}

	public function getStatusMessage()
	{
		return \XF::phrase('mcn_craftlink_recomputing_groups');
	}

	public function canCancel()
	{
		return false;
	}

	public function canTriggerByChoice()
	{
		return false;
	}
}
