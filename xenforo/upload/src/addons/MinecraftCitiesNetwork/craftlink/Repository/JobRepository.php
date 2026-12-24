<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use XF\Mvc\Entity\Repository;

/**
 * The queue of work for game servers. A server claims jobs for a lease; while the lease runs no
 * other server can claim them. A job is identified to its holder by claimed_by, which only a new
 * claim overwrites.
 */
class JobRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_job';
	public const MAX_ATTEMPTS = 10;
	/** What a server is given when it doesn't say what it can do: the types from before it could. */
	public const DEFAULT_TYPES = ['linked', 'unlinked', 'resync'];
	// A job waiting for a server: not failed, and no server's lease on it is running. Takes the current time.
	private const WAITING = 'failed = 0 AND claimed_until < ?';

	/** Queues a job and returns its ID. */
	public function queue(string $type, string $uuid, string $name, array $payload, int $targetApiKeyId = 0): int
	{
		$this->db()->insert(self::TABLE, [
			'job_type' => $type,
			'minecraft_uuid' => $uuid,
			'minecraft_name' => $name,
			// An object, so an empty payload still encodes as {} rather than []
			'payload' => json_encode((object) $payload),
			'target_api_key_id' => $targetApiKeyId,
			'create_date' => \XF::$time,
		]);

		return (int) $this->db()->lastInsertId();
	}

	/**
	 * Queues a resync of one player for any server, unless one already waits for a server to take
	 * it. One a server holds doesn't count: it may have read the groups before this request.
	 */
	public function queueResync(string $uuid, string $name): void
	{
		$waiting = $this->db()->fetchOne(
			'SELECT 1 FROM ' . self::TABLE . " WHERE job_type = 'resync' AND minecraft_uuid = ? AND " . self::WAITING . ' LIMIT 1',
			[$uuid, \XF::$time]
		);
		if (!$waiting)
		{
			$this->queue('resync', $uuid, $name, []);
		}
	}

	/**
	 * Queues a job of this type for every linked player, replacing the ones of this type no server
	 * holds yet, so asking twice doesn't double the queue. Jobs a server holds are left to finish:
	 * they may have read the state from before this request. A server whose lease ran out on a
	 * replaced job is told the job isn't held, which it treats as done.
	 */
	public function queueForAllLinks(string $type): void
	{
		$db = $this->db();
		$db->beginTransaction();
		$db->delete(self::TABLE, 'job_type = ? AND ' . self::WAITING, [$type, \XF::$time]);
		$db->query('
			INSERT INTO ' . self::TABLE . ' (job_type, minecraft_uuid, minecraft_name, payload, target_api_key_id, create_date)
			SELECT ?, minecraft_uuid, minecraft_name, ?, 0, ?
			FROM xf_mcn_craftlink_link
		', [$type, '{}', \XF::$time]);
		$db->commit();
	}

	/**
	 * Claims up to $limit jobs of these types for the key and returns their rows. Staff actions go
	 * first, so a long queue doesn't use up their time.
	 */
	public function claim(int $apiKeyId, int $limit, int $leaseSeconds, array $types = self::DEFAULT_TYPES): array
	{
		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		$actions->expire();
		if (!$types)
		{
			return [];
		}
		$candidates = $this->db()->fetchAllColumn(
			'SELECT job_id FROM ' . self::TABLE . '
			WHERE ' . self::WAITING . ' AND target_api_key_id IN (0, ?) AND job_type IN (' . $this->db()->quote($types) . ')
			ORDER BY job_type IN (' . $this->db()->quote(ActionRepository::JOB_TYPES) . ') DESC, job_id
			LIMIT ' . $limit,
			[\XF::$time, $apiKeyId]
		);

		return $candidates ? $this->take($candidates, $apiKeyId, $leaseSeconds) : [];
	}

	/**
	 * Takes those of these jobs no one holds, and returns the rows of the ones this call took. The
	 * update repeats the check, so of two claims racing for a job only one takes it. Each claim marks
	 * its jobs with its own token and reads back by it, so a claim never gets a job another claim
	 * took, even one made with the same key in the same second.
	 */
	public function take(array $jobIds, int $apiKeyId, int $leaseSeconds): array
	{
		$db = $this->db();
		$now = \XF::$time;
		$token = bin2hex(random_bytes(16));
		$ids = $db->quote($jobIds);
		$db->query(
			'UPDATE ' . self::TABLE . ' SET claimed_by = ?, claimed_until = ?, claim_token = ?
			WHERE job_id IN (' . $ids . ') AND ' . self::WAITING,
			[$apiKeyId, $now + $leaseSeconds, $token, $now]
		);

		return $db->fetchAll(
			'SELECT * FROM ' . self::TABLE . ' WHERE job_id IN (' . $ids . ') AND claim_token = ? ORDER BY job_id',
			$token
		);
	}

	/** Deletes the job if this key is still its last claimant, even after its lease ran out. */
	public function complete(int $jobId, int $apiKeyId): bool
	{
		return $this->completeAll([$jobId], $apiKeyId) === 1;
	}

	/**
	 * Completes those of these jobs the key holds, and leaves the rest to the servers that hold them.
	 * Returns how many it completed.
	 */
	public function completeAll(array $jobIds, int $apiKeyId): int
	{
		return $this->db()->delete(self::TABLE, 'job_id IN (' . $this->db()->quote($jobIds) . ') AND claimed_by = ?', $apiKeyId);
	}

	/** Releases the job for another try. After MAX_ATTEMPTS it is marked failed and logged. */
	public function fail(int $jobId, int $apiKeyId, string $reason): bool
	{
		$db = $this->db();
		$changed = $db->query(
			'UPDATE ' . self::TABLE . ' SET attempts = attempts + 1, claimed_until = 0
			WHERE job_id = ? AND claimed_by = ?',
			[$jobId, $apiKeyId]
		)->rowsAffected();
		if ($changed !== 1)
		{
			return false;
		}

		$job = $db->fetchRow('SELECT job_type, attempts FROM ' . self::TABLE . ' WHERE job_id = ?', $jobId);
		if ($job && $job['attempts'] >= self::MAX_ATTEMPTS)
		{
			$db->update(self::TABLE, ['failed' => 1], 'job_id = ?', $jobId);
			\XF::logError("CraftLink job $jobId ($job[job_type]) failed " . self::MAX_ATTEMPTS . " times: $reason");
		}

		return true;
	}
}
