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
 *
 * The stored report row lives as long as the link: Linker::release() deletes it.
 */
class GroupSync extends AbstractService
{
	public const REPORTED_TABLE = 'xf_mcn_craftlink_reported';

	/** Stores a game server's report for a linked user and applies it. A null name keeps the stored one. */
	public function applyReport(Link $link, array $groups, array $tracks, ?string $name): void
	{
		$db = $this->db();
		$db->beginTransaction();
		try
		{
			if ($name !== null)
			{
				$link->minecraft_name = $name;
				$link->saveIfChanged($saved, true, false);
			}
			if ($link->User)
			{
				$this->apply($link->User, MappingRepository::normaliseNames($groups), MappingRepository::normaliseNames($tracks),
					$this->storedRow($link->user_id));
			}
		}
		catch (\Throwable $e)
		{
			// Undoes only this report, so a batch's other players keep theirs.
			$db->rollback();
			throw $e;
		}
		$db->commit();
	}

	/** Re-applies a user's stored report, after the mappings changed. */
	public function syncStored(User $user, array $row): void
	{
		$this->apply($user, $this->decode($row['minecraft_groups']), $this->decode($row['minecraft_tracks']), $row);
	}

	/** Removes every forum group sync manages or applied from the user. */
	public function forget(User $user): void
	{
		$user->secondary_group_ids = $this->without($user, $this->managedFor($this->storedRow($user->user_id)));
		$user->saveIfChanged($saved, true, false);
	}

	/** The next batch of stored report rows, in user id order, keyed by user id. */
	public function storedRowsAfter(int $userId, int $limit): array
	{
		return $this->db()->fetchAllKeyed(
			'SELECT * FROM ' . self::REPORTED_TABLE . ' WHERE user_id > ? ORDER BY user_id LIMIT ' . $limit,
			'user_id', $userId
		);
	}

	/** @param array|null $row the user's stored report before this change, if any */
	protected function apply(User $user, array $groups, array $tracks, ?array $row): void
	{
		$target = array_values(array_diff(
			$this->getMappingRepo()->targetGroupIds($groups, $tracks),
			[$user->user_group_id]
		));
		// XenForo casts, de-duplicates and sorts the list, and saves only when it really changed.
		$user->secondary_group_ids = array_merge($this->without($user, $this->managedFor($row)), $target);
		$user->saveIfChanged($saved, true, false);

		$stored = [
			'minecraft_groups' => json_encode($groups),
			'minecraft_tracks' => json_encode($tracks),
			'applied_group_ids' => json_encode($target),
		];
		if ($row && array_intersect_key($row, $stored) == $stored)
		{
			return;
		}
		$this->db()->insert(self::REPORTED_TABLE, ['user_id' => $user->user_id] + $stored, false,
			'minecraft_groups = VALUES(minecraft_groups), minecraft_tracks = VALUES(minecraft_tracks), '
			. 'applied_group_ids = VALUES(applied_group_ids)');
	}

	/** The groups sync owns for this user: every mapped group, plus whatever it applied last time. */
	protected function managedFor(?array $row): array
	{
		return array_merge(
			$this->getMappingRepo()->index()['managed'],
			$row ? $this->decode($row['applied_group_ids']) : []
		);
	}

	/** The user's secondary groups minus these. */
	protected function without(User $user, array $groupIds): array
	{
		return array_diff($user->secondary_group_ids, $groupIds);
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
