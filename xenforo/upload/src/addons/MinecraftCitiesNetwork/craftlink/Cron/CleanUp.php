<?php

namespace MinecraftCitiesNetwork\craftlink\Cron;

use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\AppealCodeRepository;
use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;

/** Hourly: removes expired codes, and failed jobs older than 30 days. Also ends staff actions no server asked about. */
class CleanUp
{
	public static function run()
	{
		/** @var ActionRepository $actions */
		$actions = \XF::repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		$actions->expire();

		/** @var AppealCodeRepository $codes */
		$codes = \XF::repository('MinecraftCitiesNetwork\craftlink:AppealCodeRepository');
		$codes->cleanUp();

		$db = \XF::db();
		$db->delete('xf_mcn_craftlink_link_code', 'expiry_date < ?', \XF::$time);
		$db->delete(JobRepository::TABLE, 'failed = 1 AND create_date < ?', \XF::$time - 30 * 86400);
	}
}
