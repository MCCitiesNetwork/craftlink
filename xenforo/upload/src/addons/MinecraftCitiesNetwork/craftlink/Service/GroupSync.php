<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use XF\Entity\User;
use XF\Service\AbstractService;

/**
 * Applies LuckPerms groups and tracks to forum groups. Sync owns every forum group a mapping uses:
 * a member's mapped secondary groups always match what was reported. Unmapped groups and the
 * primary group are never touched. Group and track names compare in lower case, as LuckPerms stores them.
 */
class GroupSync extends AbstractService
{
	public const REPORTED_TABLE = 'xf_mcn_craftlink_reported';
	public const MAPPING_TABLE = 'xf_mcn_craftlink_mapping';

	/** Stores a game server's report for a linked user and applies it. A null name keeps the stored one. */
	public function applyReport(Link $link, array $groups, array $tracks, ?string $name): void
	{
		$groups = $this->normalise($groups);
		$tracks = $this->normalise($tracks);

		$db = $this->db();
		$db->beginTransaction();

		if ($name !== null && $name !== $link->minecraft_name)
		{
			$link->minecraft_name = $name;
			$link->save(true, false);
		}
		$db->insert(self::REPORTED_TABLE, [
			'user_id' => $link->user_id,
			'minecraft_groups' => json_encode($groups),
			'minecraft_tracks' => json_encode($tracks),
			'report_date' => \XF::$time,
		], false, 'minecraft_groups = VALUES(minecraft_groups), minecraft_tracks = VALUES(minecraft_tracks), report_date = VALUES(report_date)');

		if ($link->User)
		{
			$this->syncUser($link->User, $groups, $tracks);
		}

		$db->commit();
	}

	/**
	 * Re-applies a user's stored report, or removes every mapped group when there is none.
	 *
	 * @param int[] $released forum groups a deleted or edited mapping used that no mapping uses now; removed too
	 */
	public function syncStored(User $user, array $released = []): void
	{
		$row = $this->db()->fetchRow('SELECT minecraft_groups, minecraft_tracks FROM ' . self::REPORTED_TABLE . ' WHERE user_id = ?', $user->user_id);
		$this->syncUser($user,
			$row ? (json_decode($row['minecraft_groups'], true) ?: []) : [],
			$row ? (json_decode($row['minecraft_tracks'], true) ?: []) : [],
			$released
		);
	}

	/** Forgets a user's report and removes every mapped group from them. */
	public function forget(User $user): void
	{
		$this->db()->delete(self::REPORTED_TABLE, 'user_id = ?', $user->user_id);
		if ($user->exists())
		{
			$this->syncUser($user, [], []);
		}
	}

	public function syncUser(User $user, array $groups, array $tracks, array $released = []): void
	{
		$managed = array_merge($this->managedGroupIds(), array_map('intval', $released));
		$target = $this->targetGroupIds($this->normalise($groups), $this->normalise($tracks));
		$target = array_diff($target, [$user->user_group_id]);

		$current = array_map('intval', $user->secondary_group_ids);
		$next = array_values(array_unique(array_merge(array_diff($current, $managed), $target)));
		sort($next);
		$sortedCurrent = $current;
		sort($sortedCurrent);

		if ($next !== $sortedCurrent)
		{
			$user->secondary_group_ids = $next;
			$user->save(true, false);
		}
	}

	/** Every existing forum group any mapping uses. */
	public function managedGroupIds(): array
	{
		return array_map('intval', $this->db()->fetchAllColumn('
			SELECT DISTINCT mapping.user_group_id
			FROM ' . self::MAPPING_TABLE . ' AS mapping
			INNER JOIN xf_user_group AS user_group ON (user_group.user_group_id = mapping.user_group_id)
		'));
	}

	protected function targetGroupIds(array $groups, array $tracks): array
	{
		if (!$groups && !$tracks)
		{
			return [];
		}
		$db = $this->db();
		$conditions = [];
		if ($groups)
		{
			$conditions[] = "(mapping.source_type = 'group' AND mapping.source_name IN (" . $db->quote($groups) . '))';
		}
		if ($tracks)
		{
			$conditions[] = "(mapping.source_type = 'track' AND mapping.source_name IN (" . $db->quote($tracks) . '))';
		}

		return array_map('intval', $db->fetchAllColumn('
			SELECT DISTINCT mapping.user_group_id
			FROM ' . self::MAPPING_TABLE . ' AS mapping
			INNER JOIN xf_user_group AS user_group ON (user_group.user_group_id = mapping.user_group_id)
			WHERE ' . implode(' OR ', $conditions)
		));
	}

	protected function normalise(array $names): array
	{
		$names = array_values(array_unique(array_map(function ($name)
		{
			return strtolower(trim((string) $name));
		}, $names)));
		$names = array_values(array_filter($names, 'strlen'));
		sort($names);
		return $names;
	}
}
