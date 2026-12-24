<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use XF\Db\AbstractAdapter;
use XF\Mvc\Entity\Finder;
use XF\Mvc\Entity\Repository;

/** Stores the punishments game servers send, and finds them for the portal. */
class PunishmentRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_punishment';
	public const SOURCES = ['libertybans'];
	public const TYPES = ['ban', 'mute', 'warn', 'kick', 'deportation'];
	/** Entity\Punishment::getState()'s values. */
	public const STATES = ['active', 'expired', 'lifted'];
	/** The latest time an int column holds. end_date is a bigint, for bans that last longer. */
	public const MAX_DATE = 4294967295;

	/** @var array<string, int>|null */
	protected ?array $deportedPlayers = null;

	/**
	 * Stores one punishment as the contract sends it. Returns null, or the code of why not.
	 *
	 * @param bool $fromHolder whether the server syncing punishments sent it. Any other server's report may be old.
	 */
	public function store(string $source, array $item, bool $fromHolder): ?string
	{
		if (!$this->isValid($item))
		{
			return 'craftlink_invalid_punishment';
		}
		$uuid = is_string($item['uuid'] ?? null) ? MinecraftId::uuid($item['uuid']) : null;
		if ($uuid === null)
		{
			return 'craftlink_invalid_uuid';
		}

		[$staffUuid, $staffName] = $this->person($item, 'staff');
		[$liftedByUuid, $liftedByName] = $this->person($item, 'lifted_by');
		$report = [
			'punishment_type' => $item['type'],
			'minecraft_uuid' => $uuid,
			'minecraft_name' => $this->nameOf($item['name'] ?? null),
			// Batch bodies skip XenForo's input filter, which drops what the database can't store.
			'reason' => $this->app()->inputFilterer()->filter($item['reason'], 'str'),
			'staff_uuid' => $staffUuid,
			'staff_name' => $staffName,
			'start_date' => $item['started_at'],
			'end_date' => $item['ends_at'] ?? 0,
			'is_lifted' => (int) $item['lifted'],
			'lifted_date' => $item['lifted_at'] ?? 0,
			'lifted_by_uuid' => $liftedByUuid,
			'lifted_by_name' => $liftedByName,
			'report_date' => \XF::$time,
		];

		// Two servers adding punishments at once can deadlock; the loser tries again.
		$this->db()->executeTransaction(function (AbstractAdapter $db) use ($source, $item, $report, $fromHolder)
		{
			$known = $db->fetchRow('SELECT * FROM ' . self::TABLE . ' WHERE source = ? AND source_id = ? FOR UPDATE', [$source, $item['id']]);
			if (!$known)
			{
				$db->insert(self::TABLE, ['source' => $source, 'source_id' => $item['id']] + $report);
				return;
			}
			$row = $fromHolder ? $this->mergeCurrent($known, $report) : $this->mergeOld($known, $report);
			$db->update(self::TABLE, $row, 'punishment_id = ?', $known['punishment_id']);
		}, AbstractAdapter::ALLOW_DEADLOCK_RERUN);

		return null;
	}

	public function playerHasAny(string $uuid): bool
	{
		return (bool) $this->db()->fetchOne('SELECT 1 FROM ' . self::TABLE . ' WHERE minecraft_uuid = ? LIMIT 1', $uuid);
	}

	/**
	 * Every linked player deported now. Queried once per page, however many posters it shows.
	 *
	 * @return array<string, int> when it ends (0: no end date) by UUID
	 */
	public function deportedPlayers(): array
	{
		return $this->deportedPlayers ??= array_map('intval', $this->db()->fetchPairs(
			'SELECT punishment.minecraft_uuid, IF(MIN(punishment.end_date) = 0, 0, MAX(punishment.end_date))
			FROM ' . self::TABLE . " AS punishment
			INNER JOIN xf_mcn_craftlink_link AS link ON (link.minecraft_uuid = punishment.minecraft_uuid)
			WHERE punishment.punishment_type = 'deportation' AND punishment.is_lifted = 0
				AND (punishment.end_date = 0 OR punishment.end_date > ?)
			GROUP BY punishment.minecraft_uuid",
			\XF::$time
		));
	}

	/** Newest first, with the player's link for their current name. */
	public function findForList(): Finder
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:Punishment')
			->with(['Link', 'PendingAction', 'LiftedBy'])
			->order([['start_date', 'DESC'], ['source_id', 'DESC']]);
	}

	/** The player's own that still apply, newest first. */
	public function findActive(string $uuid): Finder
	{
		return $this->applyFilters($this->findForList()->where('minecraft_uuid', $uuid), ['state' => 'active']);
	}

	/** @param array{name?: string, type?: string, state?: string} $filters unknown values are ignored */
	public function applyFilters(Finder $finder, array $filters): Finder
	{
		$name = $filters['name'] ?? '';
		if ($name !== '')
		{
			$like = $finder->escapeLike($name, '?%');
			$finder->whereOr(['minecraft_name', 'LIKE', $like], ['Link.minecraft_name', 'LIKE', $like]);
		}
		$type = $filters['type'] ?? '';
		if (in_array($type, self::TYPES, true))
		{
			$finder->where('punishment_type', $type);
		}
		$state = $filters['state'] ?? '';
		if (in_array($state, self::STATES, true))
		{
			$finder->where('punishment_type', '<>', 'kick')->where('is_lifted', $state === 'lifted' ? 1 : 0);
			if ($state === 'expired')
			{
				$finder->where('end_date', '>', 0)->where('end_date', '<=', \XF::$time);
			}
			else if ($state === 'active')
			{
				$finder->whereOr(['end_date', '=', 0], ['end_date', '>', \XF::$time]);
			}
		}
		return $finder;
	}

	/** @param int[] $sourceIds */
	public function remove(string $source, array $sourceIds): void
	{
		if ($sourceIds)
		{
			$this->db()->delete(self::TABLE, 'source = ? AND source_id IN (' . $this->db()->quote($sourceIds) . ')', $source);
		}
	}

	/**
	 * A page of the punishments held as open: neither lifted nor past their end, and not kicks.
	 *
	 * @return array{punishments: array, more: bool}
	 */
	public function open(string $source, int $after, int $limit = 500): array
	{
		$rows = $this->db()->fetchAll($this->db()->limit(
			'SELECT source_id, punishment_type, reason, end_date FROM ' . self::TABLE . "
			WHERE source = ? AND source_id > ? AND is_lifted = 0 AND punishment_type <> 'kick' AND (end_date = 0 OR end_date > ?)
			ORDER BY source_id",
			$limit + 1
		), [$source, $after, \XF::$time]);

		return [
			'punishments' => array_map(fn(array $row) => [
				'id' => (int) $row['source_id'],
				'type' => $row['punishment_type'],
				'reason' => $row['reason'],
				'ends_at' => (int) $row['end_date'] ?: null,
			], array_slice($rows, 0, $limit)),
			'more' => count($rows) > $limit,
		];
	}

	/** The row after a report from the server syncing punishments: its values, without losing a name. */
	protected function mergeCurrent(array $known, array $report): array
	{
		$row = $report;
		$row['minecraft_name'] = $report['minecraft_name'] !== '' ? $report['minecraft_name'] : $known['minecraft_name'];
		// It is lifted once: a later report can't change when or by whom.
		$row['lifted_date'] = $known['is_lifted'] && $known['lifted_date'] ? $known['lifted_date'] : ($report['lifted_date'] ?: $known['lifted_date']);
		if ($known['is_lifted'] && ($known['lifted_date'] > \XF::$time - 300 || $report['end_date'] && $report['end_date'] <= \XF::$time + 60))
		{
			// Only the event of the lift itself brings a date, and the list the server read may be a little older.
			// After a few minutes the server is right: the lift may have failed in game.
			// Once the end has passed, the server can't tell a lifted punishment from one that ran out.
			// It already stops trying in the last minute.
			$row['is_lifted'] = 1;
		}
		$row = $this->mergePerson($known, $report, 'staff') + $row;
		if (!$known['is_lifted'] || $this->lacksName($known, $report, 'lifted_by'))
		{
			$row = $this->mergePerson($known, $report, 'lifted_by') + $row;
		}
		else
		{
			$row = ['lifted_by_uuid' => $known['lifted_by_uuid'], 'lifted_by_name' => $known['lifted_by_name']] + $row;
		}
		if ($known['is_lifted'] && !$row['is_lifted'])
		{
			// Reopened, so who lifted it before must not be named for a later lift.
			$row = ['lifted_date' => 0, 'lifted_by_uuid' => '', 'lifted_by_name' => '', 'lifted_by_user_id' => 0, 'lifted_by_username' => ''] + $row;
		}
		if ($known['punishment_type'] === 'deportation' && $report['punishment_type'] === 'mute')
		{
			// Sent by a server that doesn't recognise deportations.
			$row['punishment_type'] = $known['punishment_type'];
			$row['reason'] = $known['reason'];
		}
		else if ($known['punishment_type'] === 'deportation' && self::isShortened($report['reason'], $known['reason']))
		{
			$row['reason'] = $known['reason'];
		}
		return $row;
	}

	/**
	 * Whether a reason is only the start of this whole one, as Deportation shortens one of over 173
	 * characters to fit in its mute: the first 172, or 171 so as not to split one, and "…". It counts
	 * as Java does, two for a character outside the basic plane.
	 */
	public static function isShortened(string $reason, string $whole): bool
	{
		if (!str_ends_with($reason, '…'))
		{
			return false;
		}
		$start = substr($reason, 0, -strlen('…'));
		$units = strlen(mb_convert_encoding($start, 'UTF-16LE', 'UTF-8')) / 2;
		return ($units === 171 || $units === 172) && $whole !== $reason && str_starts_with($whole, $start);
	}

	/** The row after a report that may be old: only what was missing, that it is lifted, or that a mute is a deportation. */
	protected function mergeOld(array $known, array $report): array
	{
		$row = ['report_date' => $report['report_date']];
		if ($known['minecraft_name'] === '')
		{
			$row['minecraft_name'] = $report['minecraft_name'];
		}
		if ($this->lacksName($known, $report, 'staff'))
		{
			$row += $this->mergePerson($known, $report, 'staff');
		}
		if ($report['is_lifted'])
		{
			$row['is_lifted'] = 1;
			if (!$known['is_lifted'] || !$known['lifted_date'])
			{
				$row['lifted_date'] = $report['lifted_date'] ?: $known['lifted_date'];
			}
			if (!$known['is_lifted'] || $this->lacksName($known, $report, 'lifted_by'))
			{
				$row += $this->mergePerson($known, $report, 'lifted_by');
			}
		}
		if ($known['punishment_type'] === 'mute' && $report['punishment_type'] === 'deportation')
		{
			$row['punishment_type'] = $report['punishment_type'];
			$row['reason'] = $report['reason'];
			$row['end_date'] = $report['end_date'];
		}
		return $row;
	}

	/** Whether the known person has no name, and the report can add one without changing who it is. */
	protected function lacksName(array $known, array $report, string $prefix): bool
	{
		return $known[$prefix . '_name'] === '' && in_array($known[$prefix . '_uuid'], ['', $report[$prefix . '_uuid']], true);
	}

	/** The reported person, or the known one when the report names nobody. Never one's UUID with another's name. */
	protected function mergePerson(array $known, array $report, string $prefix): array
	{
		$uuid = $report[$prefix . '_uuid'];
		$name = $report[$prefix . '_name'];
		if ($uuid === '' && $name === '')
		{
			$uuid = $known[$prefix . '_uuid'];
			$name = $known[$prefix . '_name'];
		}
		else if ($name === '' && $uuid === $known[$prefix . '_uuid'])
		{
			$name = $known[$prefix . '_name'];
		}
		return [$prefix . '_uuid' => $uuid, $prefix . '_name' => $name];
	}

	protected function isValid(array $item): bool
	{
		return is_int($item['id'] ?? null) && $item['id'] >= 1
			&& in_array($item['type'] ?? null, self::TYPES, true)
			&& is_string($item['reason'] ?? null)
			&& is_bool($item['lifted'] ?? null)
			&& $this->isDate($item['started_at'] ?? null, self::MAX_DATE)
			&& (!isset($item['ends_at']) || $this->isDate($item['ends_at'], PHP_INT_MAX))
			&& (!isset($item['lifted_at']) || $this->isDate($item['lifted_at'], self::MAX_DATE));
	}

	protected function isDate($value, int $max): bool
	{
		return is_int($value) && $value >= 1 && $value <= $max;
	}

	/** @return array{string, string} the UUID and name of staff or whoever lifted it, each '' when not known */
	protected function person(array $item, string $prefix): array
	{
		$uuid = $item[$prefix . '_uuid'] ?? null;
		return [is_string($uuid) ? (string) MinecraftId::uuid($uuid) : '', $this->nameOf($item[$prefix . '_name'] ?? null)];
	}

	/** The name, or '' when there is none. History can hold odd names, which don't stop a punishment being stored. */
	protected function nameOf($name): string
	{
		return is_string($name) ? (string) MinecraftId::name($name) : '';
	}
}
