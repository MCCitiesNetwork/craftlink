<?php

namespace MinecraftCitiesNetwork\craftlink\Job;

use MinecraftCitiesNetwork\craftlink\Service\GroupSync;
use XF\Job\AbstractJob;

/**
 * Re-applies forum groups to every member with a stored report, after the mappings changed. Only linked
 * members have one. Works in batches: one query each for the reports and their users, and the mappings once.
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
			$rows = $sync->storedRowsAfter($this->data['last_user_id'], self::BATCH_SIZE);
			if (!$rows)
			{
				return $this->complete();
			}

			$users = $this->app->finder('XF:User')->where('user_id', array_keys($rows))->fetch();
			foreach ($users AS $userId => $user)
			{
				$sync->syncStored($user, $rows[$userId]);
			}
			$this->data['last_user_id'] = (int) array_key_last($rows);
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
