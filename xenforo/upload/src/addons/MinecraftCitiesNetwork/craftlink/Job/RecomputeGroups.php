<?php

namespace MinecraftCitiesNetwork\craftlink\Job;

use MinecraftCitiesNetwork\craftlink\Service\GroupSync;
use XF\Job\AbstractJob;

/**
 * Re-applies forum groups to every linked member from their stored report, after a mapping changed.
 * 'released' lists forum groups a mapping used before the change that no mapping uses now, so they
 * are taken away too.
 */
class RecomputeGroups extends AbstractJob
{
	public const BATCH_SIZE = 200;

	protected $defaultData = [
		'last_user_id' => 0,
		'released' => [],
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
			foreach ($userIds AS $userId)
			{
				$this->data['last_user_id'] = (int) $userId;
				$user = $this->app->em()->find('XF:User', $userId);
				if ($user)
				{
					$sync->syncStored($user, $this->data['released']);
				}
			}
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
