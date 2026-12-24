<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use XF\Mvc\Entity\Repository;

/**
 * Finds API keys shared by more than one game server. Each running plugin sends a random instance
 * ID, new each time it starts. A key is seen to be shared when an instance reports after another
 * instance has reported since its own last report: both are running. A restarted server is never
 * flagged, because the old instance never reports again. Once seen, the key counts as shared for
 * {@see SHARED_KEY_HOLD_SECONDS}, so a server that reports twice between the other's reports, as
 * when its player count changes, is still told.
 */
class ServerRepository extends Repository
{
	public const SERVER_TABLE = 'xf_mcn_craftlink_server';
	public const INSTANCE_TABLE = 'xf_mcn_craftlink_server_instance';
	/** How long an instance's report counts, well over the plugin's 30-second heartbeat. */
	public const SHARED_KEY_WINDOW_SECONDS = 300;
	/** How long a key counts as shared after it was last seen to be: three of the plugin's heartbeats. */
	public const SHARED_KEY_HOLD_SECONDS = 90;

	/** Whether a server that reported in the last minute can do this, one of ActionRepository::ABILITIES. */
	public function canAct(string $ability): bool
	{
		return (bool) $this->db()->fetchOne('SELECT 1 FROM ' . self::SERVER_TABLE . ' WHERE report_date >= ? AND FIND_IN_SET(?, actions) LIMIT 1',
			[\XF::$time - 60, $ability]);
	}

	/**
	 * Records this instance's report, after the key's server row was written. Returns whether
	 * another server uses the key too. The first time in a while, it is written to the error log.
	 */
	public function recordInstance(int $apiKeyId, string $keyTitle, string $instanceId): bool
	{
		$db = $this->db();
		$now = \XF::$time;
		$since = $now - self::SHARED_KEY_WINDOW_SECONDS;

		$db->delete(self::INSTANCE_TABLE, 'api_key_id = ? AND report_date < ?', [$apiKeyId, $since]);
		// This instance's last report, and the latest of any other instance, or null when there is none.
		[$previous, $othersLatest] = array_values($db->fetchRow(
			'SELECT MAX(IF(instance_id = ?, report_date, NULL)), MAX(IF(instance_id <> ?, report_date, NULL))
			FROM ' . self::INSTANCE_TABLE . ' WHERE api_key_id = ?',
			[$instanceId, $instanceId, $apiKeyId]
		));
		// Each instance writes only its own row, so two servers reporting at once can't lose each other's.
		$db->insert(self::INSTANCE_TABLE, [
			'api_key_id' => $apiKeyId,
			'instance_id' => $instanceId,
			'report_date' => $now,
		], false, 'report_date = VALUES(report_date)');

		$seenShared = $previous !== null && $othersLatest !== null && (int) $othersLatest > (int) $previous;
		if (!$seenShared)
		{
			$lastSeen = (int) $db->fetchOne('SELECT shared_key_date FROM ' . self::SERVER_TABLE . ' WHERE api_key_id = ?', $apiKeyId);
			return $lastSeen >= $now - self::SHARED_KEY_HOLD_SECONDS;
		}

		// Conditional, so of two servers finding it at once only one logs it.
		$newlyShared = $db->query(
			'UPDATE ' . self::SERVER_TABLE . ' SET shared_key_date = ? WHERE api_key_id = ? AND shared_key_date < ?',
			[$now, $apiKeyId, $since]
		)->rowsAffected() === 1;
		if ($newlyShared)
		{
			\XF::logError("CraftLink: more than one game server reports with the API key \"$keyTitle\" (ID $apiKeyId). "
				. "Give each server its own key, or they may run each other's jobs.");
		}
		else
		{
			$db->update(self::SERVER_TABLE, ['shared_key_date' => $now], 'api_key_id = ?', $apiKeyId);
		}

		return true;
	}
}
