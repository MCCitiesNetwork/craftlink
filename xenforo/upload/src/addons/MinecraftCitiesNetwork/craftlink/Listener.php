<?php

namespace MinecraftCitiesNetwork\craftlink;

use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use XF\Service\User\ContentChangeService;

class Listener
{
	/** When a member is merged, renamed or deleted, their appeals, votes and actions go with them, or stay under the old name. */
	public static function userContentChangeInit(ContentChangeService $service, array &$updates): void
	{
		$updates['xf_mcn_craftlink_appeal'] = [
			['user_id', 'username'],
			['decide_user_id', 'decide_username'],
		];
		$updates['xf_mcn_craftlink_appeal_message'] = ['user_id', 'username'];
		$updates['xf_mcn_craftlink_appeal_vote'] = ['user_id', 'username'];
		$updates['xf_mcn_craftlink_action'] = ['user_id', 'username'];
		$updates['xf_mcn_craftlink_punishment'] = ['lifted_by_user_id', 'lifted_by_username'];
	}

	/** Of two merged members who voted on the same appeal, only the vote of the one who stays counts. */
	public static function userContentChangeSteps(array &$steps, ContentChangeService $service): void
	{
		if ($service->getNewUserId())
		{
			$table = AppealRepository::VOTE_TABLE;
			\XF::db()->query("DELETE old FROM $table AS old INNER JOIN $table AS kept ON (kept.appeal_id = old.appeal_id AND kept.user_id = ?) WHERE old.user_id = ?",
				[$service->getNewUserId(), $service->getOriginalUserId()]);
		}
	}
}
