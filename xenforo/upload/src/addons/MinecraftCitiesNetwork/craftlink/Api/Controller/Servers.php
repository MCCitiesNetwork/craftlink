<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

/** api/craftlink/servers/status: a game server reports its players and version. See contract/v1. */
class Servers extends AbstractServerController
{
	public function actionPostStatus()
	{
		$online = $this->request->get('players_online');
		$max = $this->request->get('players_max');
		$version = $this->request->get('version');
		if (!is_int($online) || !is_int($max) || $online < 0 || $max < 0
			|| !is_string($version) || strlen($version) > 32)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_status'), 'craftlink_invalid_status', null, 400);
		}

		$this->app()->db()->insert('xf_mcn_craftlink_server', [
			'api_key_id' => \XF::apiKey()->api_key_id,
			'players_online' => $online,
			'players_max' => $max,
			'version' => $version,
			'report_date' => \XF::$time,
		], false, 'players_online = VALUES(players_online), players_max = VALUES(players_max), version = VALUES(version), report_date = VALUES(report_date)');

		return $this->apiSuccess();
	}
}
