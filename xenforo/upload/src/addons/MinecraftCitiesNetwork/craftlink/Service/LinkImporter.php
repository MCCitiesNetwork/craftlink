<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use XF\Service\AbstractService;

/**
 * Copies links from the old MineSync add-on (its xf_user.ncms_uuid and ncms_username columns),
 * and its group and track mappings.
 * It only reads the old data, and can run again: users who already have a link are skipped.
 * Imported links queue no jobs, so nobody gets their on-link rewards a second time.
 */
class LinkImporter extends AbstractService
{
	public const REPORT_KEY = 'mcnCraftlinkImport';

	public static function hasOldData(): bool
	{
		return \XF::db()->getSchemaManager()->columnExists('xf_user', 'ncms_uuid');
	}

	/**
	 * UUIDs (lower case, no hyphens) that more than one user claims. Found once over the whole
	 * column, so a duplicate split across batches is still caught.
	 */
	public function duplicateKeys(): array
	{
		$keys = $this->db()->fetchAllColumn("
			SELECT LOWER(REPLACE(ncms_uuid, '-', '')) AS uuid_key
			FROM xf_user
			WHERE ncms_uuid <> ''
			GROUP BY uuid_key
			HAVING COUNT(*) > 1
		");

		return array_fill_keys($keys, true);
	}

	/**
	 * Imports up to $limit users after $afterUserId and adds to $report
	 * (imported, already, problems). Returns ['last_user_id' => int, 'done' => bool].
	 */
	public function importBatch(int $afterUserId, int $limit, array $duplicates, array &$report): array
	{
		$db = $this->db();
		$rows = $db->fetchAll("
			SELECT user_id, username, ncms_uuid, ncms_username
			FROM xf_user
			WHERE ncms_uuid <> '' AND user_id > ?
			ORDER BY user_id
			LIMIT $limit
		", $afterUserId);

		$lastUserId = $afterUserId;
		foreach ($rows AS $row)
		{
			$lastUserId = (int) $row['user_id'];
			$uuid = MinecraftId::uuid($row['ncms_uuid']);

			if ($uuid === null)
			{
				$report['problems'][] = $this->problem($row, 'invalid');
				continue;
			}
			if (isset($duplicates[str_replace('-', '', $uuid)]))
			{
				$report['problems'][] = $this->problem($row, 'duplicate');
				continue;
			}
			if ($db->fetchOne('SELECT 1 FROM xf_mcn_craftlink_link WHERE user_id = ?', $row['user_id']))
			{
				$report['already']++;
				continue;
			}
			if ($db->fetchOne('SELECT 1 FROM xf_mcn_craftlink_link WHERE minecraft_uuid = ?', $uuid))
			{
				$report['problems'][] = $this->problem($row, 'linked_to_other');
				continue;
			}

			// A blank or unusable old name stays blank; the pages show the UUID instead.
			$name = MinecraftId::name($row['ncms_username']) ?? '';
			$db->insert('xf_mcn_craftlink_link', [
				'user_id' => $row['user_id'],
				'minecraft_uuid' => $uuid,
				'minecraft_name' => $name,
				'link_date' => \XF::$time,
			]);
			$report['imported']++;
		}

		return ['last_user_id' => $lastUserId, 'done' => count($rows) < $limit];
	}

	/**
	 * Copies MineSync's group and track mappings into CraftLink's, in lower case, skipping blank names
	 * and mappings that already exist. Reads only. Returns how many mappings were added.
	 */
	public function importMappings(): int
	{
		$db = $this->db();
		$sm = $db->getSchemaManager();
		$sources = [
			'group' => ['ncms_group', 'ncms_group_xf_group', 'ncms_group_id', 'mc_group_id'],
			'track' => ['ncms_track', 'ncms_track_xf_group', 'ncms_track_id', 'mc_track_id'],
		];

		$added = 0;
		foreach ($sources AS $type => [$table, $joinTable, $joinColumn, $nameColumn])
		{
			if (!$sm->tableExists($table) || !$sm->tableExists($joinTable))
			{
				continue;
			}
			$rows = $db->fetchAll("
				SELECT source.$nameColumn AS source_name, mapping.xf_group_id
				FROM $table AS source
				INNER JOIN $joinTable AS mapping ON (mapping.$joinColumn = source.id)
			");
			foreach ($rows AS $row)
			{
				$name = strtolower(trim($row['source_name']));
				if ($name === '' || strlen($name) > 64)
				{
					continue;
				}
				$added += $db->insert('xf_mcn_craftlink_mapping', [
					'source_type' => $type,
					'source_name' => $name,
					'user_group_id' => (int) $row['xf_group_id'],
				], false, false, 'IGNORE');
			}
		}

		return $added;
	}

	protected function problem(array $row, string $reason): array
	{
		return [
			'user_id' => (int) $row['user_id'],
			'username' => $row['username'],
			'value' => $row['ncms_uuid'],
			'reason' => $reason,
		];
	}
}
