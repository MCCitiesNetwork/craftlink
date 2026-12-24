<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use XF\Db\AbstractAdapter;
use XF\Mvc\Entity\Repository;

/**
 * Which game server reads each source's history, and how far it has got. One server at a time holds
 * the lease. A full read goes through history from the beginning; at its end, the forum deletes the
 * punishments it didn't find.
 */
class PunishmentSyncRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_punishment_sync';
	public const LEASE_SECONDS = 90;
	/** A full read that misses this many punishments, and over half, deletes none: the database is probably the wrong one. */
	public const PROTECT_FROM = 20;

	/**
	 * Gives the lease to this server, or renews it, unless another server holds it.
	 *
	 * @param string[] $labels what the server recognises beyond the source's own types
	 *
	 * @return array{granted: bool, lease_seconds: int, cursor: ?array, full_read: bool}
	 */
	public function lease(string $source, int $apiKeyId, string $instanceId, array $labels): array
	{
		// On its own, before the transaction: two servers inserting inside one could deadlock.
		$this->db()->insert(self::TABLE, ['source' => $source, 'labels' => '[]', 'read_started' => \XF::$time], false, false, 'IGNORE');

		$sync = $this->db()->executeTransaction(function () use ($source, $apiKeyId, $instanceId, $labels)
		{
			$sync = $this->lockedState($source);
			$free = $sync['instance_id'] === '' || $sync['lease_until'] < \XF::$time;
			if (!$free && !$this->isHolder($sync, $apiKeyId, $instanceId))
			{
				return null;
			}

			$known = json_decode($sync['labels'], true) ?: [];
			$all = array_values(array_unique(array_merge($known, $labels)));
			if (count($all) > count($known))
			{
				// Older punishments need the new label too.
				$this->restartRead($source);
				$this->db()->update(self::TABLE, ['labels' => json_encode($all)], 'source = ?', $source);
			}
			$this->db()->update(self::TABLE, [
				'api_key_id' => $apiKeyId,
				'instance_id' => $instanceId,
				'lease_until' => \XF::$time + self::LEASE_SECONDS,
			], 'source = ?', $source);

			return $this->state($source);
		}, AbstractAdapter::ALLOW_DEADLOCK_RERUN);

		return [
			'granted' => $sync !== null,
			'lease_seconds' => self::LEASE_SECONDS,
			'cursor' => $sync && $sync['cursor_id'] ? ['started_at' => (int) $sync['cursor_start'], 'id' => (int) $sync['cursor_id']] : null,
			'full_read' => $sync && $sync['read_started'],
		];
	}

	public function holds(string $source, int $apiKeyId, string $instanceId): bool
	{
		$sync = $this->state($source);
		return $sync && $this->isHolder($sync, $apiKeyId, $instanceId);
	}

	/** Moves the cursor, unless this server has lost the lease since its request was checked. */
	public function moveCursor(string $source, int $apiKeyId, string $instanceId, int $startedAt, int $id): void
	{
		$this->db()->update(self::TABLE, ['cursor_start' => $startedAt, 'cursor_id' => $id],
			'source = ? AND api_key_id = ? AND instance_id = ?', [$source, $apiKeyId, $instanceId]);
	}

	/**
	 * Ends a full read: deletes what it didn't find, unless that would be {@see PROTECT_FROM} or more
	 * and over half. Does nothing when none is running, or this server has lost the lease.
	 */
	public function finishFullRead(string $source, int $apiKeyId, string $instanceId): void
	{
		$this->db()->executeTransaction(function (AbstractAdapter $db) use ($source, $apiKeyId, $instanceId)
		{
			$sync = $this->lockedState($source);
			if (!$sync || !$sync['read_started'] || !$this->isHolder($sync, $apiKeyId, $instanceId))
			{
				return;
			}

			[$total, $missing] = array_map('intval', array_values($db->fetchRow(
				'SELECT COUNT(*), COALESCE(SUM(report_date < ?), 0) FROM ' . PunishmentRepository::TABLE . ' WHERE source = ?',
				[$sync['read_started'], $source]
			)));
			$held = $missing >= self::PROTECT_FROM && $missing * 2 > $total;
			if (!$held)
			{
				$db->delete(PunishmentRepository::TABLE, 'source = ? AND report_date < ?', [$source, $sync['read_started']]);
			}
			$db->update(self::TABLE, ['read_started' => 0, 'removal_held' => (int) $held], 'source = ?', $source);
		}, AbstractAdapter::ALLOW_DEADLOCK_RERUN);
	}

	/**
	 * The next read starts from the beginning. Also ends the holder's claim, so that a request already
	 * on its way can't undo this. lease_until stays, because it shows when a server last synced.
	 */
	public function restartRead(string $source): void
	{
		$this->db()->update(self::TABLE, [
			'cursor_start' => 0,
			'cursor_id' => 0,
			'read_started' => \XF::$time,
			'removal_held' => 0,
			'instance_id' => '',
		], 'source = ?', $source);
	}

	public function state(string $source): ?array
	{
		return $this->db()->fetchRow('SELECT * FROM ' . self::TABLE . ' WHERE source = ?', $source) ?: null;
	}

	protected function lockedState(string $source): ?array
	{
		return $this->db()->fetchRow('SELECT * FROM ' . self::TABLE . ' WHERE source = ? FOR UPDATE', $source) ?: null;
	}

	protected function isHolder(array $sync, int $apiKeyId, string $instanceId): bool
	{
		return (int) $sync['api_key_id'] === $apiKeyId && $sync['instance_id'] === $instanceId && $sync['lease_until'] >= \XF::$time;
	}
}
