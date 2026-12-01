<?php

namespace MinecraftCitiesNetwork\craftlink\Cron;

/** Hourly: removes expired link codes, and failed jobs older than 30 days. */
class CleanUp
{
	public static function run()
	{
		$db = \XF::db();
		$db->delete('xf_mcn_craftlink_link_code', 'expiry_date < ?', \XF::$time);
		$db->delete('xf_mcn_craftlink_job', 'failed = 1 AND create_date < ?', \XF::$time - 30 * 86400);
	}
}
