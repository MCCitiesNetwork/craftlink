<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Repository\MappingRepository;
use XF\Entity\User;
use XF\Service\AbstractService;

/**
 * Applies LuckPerms groups and tracks to forum groups. Sync owns every forum group a mapping uses: a
 * member's mapped secondary groups always match what was reported. It also owns the groups it applied
 * last time, which it records, so a group whose mapping was deleted is removed too. Unmapped groups and
 * the primary group are never touched.
 */
class GroupSync extends AbstractService
{
	public const REPORTED_TABLE = 'xf_mcn_craftlink_reported';

	/** Stores a game server's report for a linked user and applies it. A null name keeps the stored one. */
	public function applyReport(Link $link, array $groups, array $tracks, ?string $name): void
	{
		$db = $this->db();
		$db->beginTransaction();

		if ($name !== null && $name !== $link->minecraft_name)
		{
			$link->minecraft_name = $name;
			$link->save(true, false);
		}
		if ($link->User)
		{
			$this->apply($link->User, MappingRepository::normaliseNames($groups), MappingRepository::normaliseNames($tracks),
				$this->storedRow($link->user_id));
		}

		$db->commit();
	}

	/**
	 * Re-applies a user's stored report, after the mappings changed.
	 *
	 * @param array|null $row the user's stored report row when the caller already loaded it, else null to load it
	 */
	public function syncStored(User $user, ?array $row = null): void
	{
		$row = $row ?? $this->storedRow($user->user_id);
		if ($row)
		{
			$this->apply($user, $this->decode($row['minecraft_groups']), $this->decode($row['minecraft_tracks']), $row);
		}
	}

	/** Removes every forum group sync manages or applied from the user, and forgets their report. */
	public function forget(User $user): void
	{
		$row = $this->storedRow($user->user_id);
		$this->setSecondaryGroups($user, $this->without($user, $this->managedFor($row)));
		$this->db()->delete(self::REPORTED_TABLE, 'user_id = ?', $user->user_id);
	}

	/** Loads stored report rows for many users at once, keyed by user id. */
	public function storedRows(array $userIds): array
	{
		if (!$userIds)
		{
			return [];
		}
		$db = $this->db();
		return $db->fetchAllKeyed('SELECT * FROM ' . self::REPORTED_TABLE . ' WHERE user_id IN (' . $db->quote($userIds) . ')', 'user_id');
	}

	/** @param array|null $row the user's stored report before this change, if any */
	protected function apply(User $user, array $groups, array $tracks, ?array $row): void
	{
		$target = array_values(array_diff(
			$this->getMappingRepo()->targetGroupIds($groups, $tracks),
			[$user->user_group_id]
		));
		$this->setSecondaryGroups($user, array_merge($this->without($user, $this->managedFor($row)), $target));

		$this->db()->insert(self::REPORTED_TABLE, [
			'user_id' => $user->user_id,
			'minecraft_groups' => json_encode($groups),
			'minecraft_tracks' => json_encode($tracks),
			'applied_group_ids' => json_encode($target),
			'report_date' => \XF::$time,
		], false, 'minecraft_groups = VALUES(minecraft_groups), minecraft_tracks = VALUES(minecraft_tracks), '
			. 'applied_group_ids = VALUES(applied_group_ids), report_date = VALUES(report_date)');
	}

	/** The groups sync owns for this user: every mapped group, plus whatever it applied last time. */
	protected function managedFor(?array $row): array
	{
		return array_merge(
			$this->getMappingRepo()->index()['managed'],
			$row ? array_map('intval', $this->decode($row['applied_group_ids'])) : []
		);
	}

	/** The user's secondary groups minus these. */
	protected function without(User $user, array $groupIds): array
	{
		return array_diff(array_map('intval', $user->secondary_group_ids), $groupIds);
	}

	protected function setSecondaryGroups(User $user, array $groupIds): void
	{
		$next = array_values(array_unique(array_map('intval', $groupIds)));
		sort($next);
		$current = array_map('intval', $user->secondary_group_ids);
		sort($current);
		if ($next !== $current)
		{
			$user->secondary_group_ids = $next;
			$user->save(true, false);
		}
	}

	protected function storedRow(int $userId): ?array
	{
		return $this->db()->fetchRow('SELECT * FROM ' . self::REPORTED_TABLE . ' WHERE user_id = ?', $userId) ?: null;
	}

	protected function decode(?string $json): array
	{
		$value = json_decode((string) $json, true);
		return is_array($value) ? $value : [];
	}

	protected function getMappingRepo(): MappingRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:MappingRepository');
	}
}
