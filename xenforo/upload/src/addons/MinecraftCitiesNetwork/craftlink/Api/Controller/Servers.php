<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\ServerRepository;

/** api/craftlink/servers/status: a game server reports its player counts, and is told if its key is shared. See contract/v1. */
class Servers extends AbstractServerController
{
	public function actionPostStatus()
	{
		$online = $this->request->get('players_online');
		$max = $this->request->get('players_max');
		// Optional, so a plugin that doesn't send it still reports; it then can't be told of a shared key.
		$instance = $this->request->get('instance_id', null);
		$instanceId = is_string($instance) ? MinecraftId::uuid($instance) : null;
		// The staff actions it can carry out. A plugin from before them doesn't send any.
		$actions = $this->request->get('actions', []);
		if (!$this->isStringList($actions) || !is_int($online) || !is_int($max) || $online < 0 || $max < 0 || $instance !== null && $instanceId === null)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_status'), 'craftlink_invalid_status', null, 400);
		}

		$key = \XF::apiKey();
		$this->app()->db()->insert(ServerRepository::SERVER_TABLE, [
			'api_key_id' => $key->api_key_id,
			'players_online' => $online,
			'players_max' => $max,
			'report_date' => \XF::$time,
			'actions' => implode(',', array_intersect(ActionRepository::ABILITIES, $actions)),
		], false, 'actions = VALUES(actions), players_online = VALUES(players_online), players_max = VALUES(players_max), report_date = VALUES(report_date)');

		/** @var ServerRepository $servers */
		$servers = $this->repository('MinecraftCitiesNetwork\craftlink:ServerRepository');
		$shared = $instanceId !== null && $servers->recordInstance($key->api_key_id, $key->title, $instanceId);

		return $this->apiSuccess(['shared_key' => $shared]);
	}
}
