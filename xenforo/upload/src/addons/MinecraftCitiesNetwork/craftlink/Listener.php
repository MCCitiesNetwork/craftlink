<?php

namespace MinecraftCitiesNetwork\craftlink;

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
}
