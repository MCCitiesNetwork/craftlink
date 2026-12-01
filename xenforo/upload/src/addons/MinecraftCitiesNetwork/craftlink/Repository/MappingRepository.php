<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use XF\Mvc\Entity\Repository;

/** LuckPerms group or track -> forum group mappings. One row per forum group. */
class MappingRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_mapping';
	public const TYPES = ['group', 'track'];

	/** Every mapping, as [type, name, user_group_ids], ordered by type then name. */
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

	/** @return int[] every forum group any mapping uses, whether or not it still exists */
	public function usedGroupIds(): array
	{
		return array_map('intval', $this->db()->fetchAllColumn('SELECT DISTINCT user_group_id FROM ' . self::TABLE));
	}

	/** Replaces one source's forum groups. Returns the groups no mapping uses any more. */
	public function replace(string $type, string $name, array $userGroupIds, ?array $original = null): array
	{
		$db = $this->db();
		$before = $this->usedGroupIds();
		$db->beginTransaction();
		if ($original)
		{
			$db->delete(self::TABLE, 'source_type = ? AND source_name = ?', [$original['type'], $original['name']]);
		}
		$db->delete(self::TABLE, 'source_type = ? AND source_name = ?', [$type, $name]);
		foreach (array_unique(array_map('intval', $userGroupIds)) AS $userGroupId)
		{
			$db->insert(self::TABLE, ['source_type' => $type, 'source_name' => $name, 'user_group_id' => $userGroupId]);
		}
		$db->commit();

		return array_values(array_diff($before, $this->usedGroupIds()));
	}

	/** Deletes one source's mapping. Returns the groups no mapping uses any more. */
	public function remove(string $type, string $name): array
	{
		$before = $this->usedGroupIds();
		$this->db()->delete(self::TABLE, 'source_type = ? AND source_name = ?', [$type, $name]);
		return array_values(array_diff($before, $this->usedGroupIds()));
	}

	/** Re-applies forum groups to every linked member in the background. */
	public function recomputeAll(array $released = []): void
	{
		\XF::app()->jobManager()->enqueue('MinecraftCitiesNetwork\craftlink:RecomputeGroups', ['released' => $released], false);
	}
}
