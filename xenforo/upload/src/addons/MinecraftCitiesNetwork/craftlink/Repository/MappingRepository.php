<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use XF\Mvc\Entity\Repository;

/**
 * LuckPerms group or track -> forum group mappings, one row per forum group. The only writer of the
 * mapping table: every change queues a recompute of linked members' forum groups.
 */
class MappingRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_mapping';
	public const TYPES = ['group', 'track'];
	public const MAX_NAME_LENGTH = 64;

	/** @var array|null The mappings to existing forum groups, loaded once per request; see index(). */
	protected $index;

	/** LuckPerms stores names in lower case; every name is compared that way. */
	public static function normaliseName(string $name): string
	{
		return strtolower(trim($name));
	}

	/** The source's name normalised, or null when the type is unknown or the name blank or too long. */
	public static function validSource(string $type, string $name): ?string
	{
		$name = self::normaliseName($name);
		return in_array($type, self::TYPES, true) && $name !== '' && strlen($name) <= self::MAX_NAME_LENGTH
			? $name
			: null;
	}

	/** @return string[] the names normalised, without blanks or repeats, sorted */
	public static function normaliseNames(array $names): array
	{
		$names = array_filter(array_unique(array_map(function ($name)
		{
			return self::normaliseName((string) $name);
		}, $names)), 'strlen');
		sort($names);
		return array_values($names);
	}

	/** Every mapping, as [type, name, user_group_ids], ordered by type then name. For the ACP list. */
	public function all(): array
	{
		$mappings = [];
		foreach ($this->db()->fetchAll('SELECT * FROM ' . self::TABLE . ' ORDER BY source_type, source_name, user_group_id') AS $row)
		{
			$key = $row['source_type'] . ':' . $row['source_name'];
			$mappings[$key]['type'] = $row['source_type'];
			$mappings[$key]['name'] = $row['source_name'];
			$mappings[$key]['user_group_ids'][] = (int) $row['user_group_id'];
		}
		return array_values($mappings);
	}

	/** @return int[] */
	public function groupIdsFor(string $type, string $name): array
	{
		return array_map('intval', $this->db()->fetchAllColumn(
			'SELECT user_group_id FROM ' . self::TABLE . ' WHERE source_type = ? AND source_name = ?', [$type, $name]
		));
	}

	/**
	 * Every forum group mappings use (the "managed" groups), and which ones each group or track maps to.
	 * Mappings to deleted forum groups are left out. One query, cached until the mappings change.
	 *
	 * @return array{managed: int[], group: array<string, int[]>, track: array<string, int[]>}
	 */
	public function index(): array
	{
		if ($this->index === null)
		{
			$index = ['managed' => [], 'group' => [], 'track' => []];
			$rows = $this->db()->fetchAll('
				SELECT mapping.source_type, mapping.source_name, mapping.user_group_id
				FROM ' . self::TABLE . ' AS mapping
				INNER JOIN xf_user_group AS user_group ON (user_group.user_group_id = mapping.user_group_id)
			');
			foreach ($rows AS $row)
			{
				$userGroupId = (int) $row['user_group_id'];
				$index['managed'][$userGroupId] = $userGroupId;
				$index[$row['source_type']][$row['source_name']][] = $userGroupId;
			}
			$index['managed'] = array_values($index['managed']);
			$this->index = $index;
		}
		return $this->index;
	}

	/** @return int[] the forum groups these normalised groups and tracks map to */
	public function targetGroupIds(array $groups, array $tracks): array
	{
		$index = $this->index();
		$target = [];
		foreach ($groups AS $group)
		{
			$target = array_merge($target, $index['group'][$group] ?? []);
		}
		foreach ($tracks AS $track)
		{
			$target = array_merge($target, $index['track'][$track] ?? []);
		}
		return array_values(array_unique($target));
	}

	/** Replaces one source's forum groups (and renames it, when $original differs). */
	public function replace(string $type, string $name, array $userGroupIds, ?array $original = null): void
	{
		$db = $this->db();
		$db->beginTransaction();
		if ($original)
		{
			$db->delete(self::TABLE, 'source_type = ? AND source_name = ?', [$original['type'], $original['name']]);
		}
		$db->delete(self::TABLE, 'source_type = ? AND source_name = ?', [$type, $name]);
		$db->insertBulk(self::TABLE, array_map(function ($userGroupId) use ($type, $name)
		{
			return ['source_type' => $type, 'source_name' => $name, 'user_group_id' => $userGroupId];
		}, array_values(array_unique(array_map('intval', $userGroupIds)))));
		$db->commit();

		$this->changed();
	}

	public function remove(string $type, string $name): void
	{
		$this->db()->delete(self::TABLE, 'source_type = ? AND source_name = ?', [$type, $name]);
		$this->changed();
	}

	/**
	 * Adds mappings that don't exist yet, skipping blank or over-long names.
	 *
	 * @param array $rows each [type, name, user_group_id]
	 * @return int how many were added
	 */
	public function addMany(array $rows): int
	{
		$values = [];
		foreach ($rows AS [$type, $name, $userGroupId])
		{
			$name = self::validSource($type, $name);
			if ($name !== null)
			{
				$values[] = ['source_type' => $type, 'source_name' => $name, 'user_group_id' => (int) $userGroupId];
			}
		}
		$added = $values ? $this->db()->insertBulk(self::TABLE, $values, false, false, 'IGNORE') : 0;
		if ($added)
		{
			$this->changed();
		}
		return $added;
	}

	/** Mappings changed: forget the cached index and re-apply every linked member's forum groups. */
	protected function changed(): void
	{
		$this->index = null;
		\XF::app()->jobManager()->enqueueUnique('mcnCraftlinkRecompute', 'MinecraftCitiesNetwork\craftlink:RecomputeGroups', [], false);
	}
}
