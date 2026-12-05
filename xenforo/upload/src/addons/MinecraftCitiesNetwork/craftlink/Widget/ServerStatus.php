<?php

namespace MinecraftCitiesNetwork\craftlink\Widget;

use MinecraftCitiesNetwork\craftlink\Repository\ServerRepository;
use XF\Widget\AbstractWidget;

/**
 * Each game server that reported in the last day, whether it is online, and its players. A server
 * is offline when its last report is over a minute old; plugins report when their
 * counts change, and at least every 30 seconds.
 */
class ServerStatus extends AbstractWidget
{
	public const OFFLINE_AFTER_SECONDS = 60;
	public const FORGET_AFTER_SECONDS = 86400;

	public function render()
	{
		$servers = $this->app->db()->fetchAll('
			SELECT server.*, api_key.title
			FROM ' . ServerRepository::SERVER_TABLE . ' AS server
			INNER JOIN xf_api_key AS api_key ON (api_key.api_key_id = server.api_key_id)
			WHERE server.report_date > ?
			ORDER BY api_key.title
		', \XF::$time - self::FORGET_AFTER_SECONDS);

		$total = 0;
		foreach ($servers AS &$server)
		{
			$server['online'] = $server['report_date'] >= \XF::$time - self::OFFLINE_AFTER_SECONDS;
			if ($server['online'])
			{
				$total += $server['players_online'];
			}
		}

		return $this->renderer('mcn_craftlink_widget_server_status', [
			'servers' => $servers,
			'total' => $total,
		]);
	}

	public function getOptionsTemplate()
	{
		return null;
	}
}
