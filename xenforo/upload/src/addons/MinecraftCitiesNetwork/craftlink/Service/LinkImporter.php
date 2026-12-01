<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\MappingRepository;
use XF\Service\AbstractService;

/**
 * Copies links from the old MineSync add-on (its xf_user.ncms_uuid and ncms_username columns), and its
 * group and track mappings. It only reads the old data, and can run again: users who already have a
 * link are skipped. Imported links queue no jobs, so nobody gets their on-link rewards a second time.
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
	 * Imports up to $limit users after $afterUserId.
	 *
	 * @return array{last_user_id: int, done: bool, imported: int, already: int, problems: array}
	 */
	public function importBatch(int $afterUserId, int $limit, array $duplicates): array
	{
		$db = $this->db();
		$rows = $db->fetchAll("
			SELECT user_id, username, ncms_uuid, ncms_username
			FROM xf_user
			WHERE ncms_uuid <> '' AND user_id > ?
			ORDER BY user_id
			LIMIT $limit
		", $afterUserId);

		$result = ['last_user_id' => $afterUserId, 'done' => count($rows) < $limit, 'imported' => 0, 'already' => 0, 'problems' => []];
		if (!$rows)
		{
			return $result;
		}
		$result['last_user_id'] = (int) end($rows)['user_id'];

		$uuids = [];
		foreach ($rows AS $row)
		{
			$uuids[$row['user_id']] = MinecraftId::uuid($row['ncms_uuid']);
		}
		$alreadyLinked = array_fill_keys($db->fetchAllColumn(
			'SELECT user_id FROM xf_mcn_craftlink_link WHERE user_id IN (' . $db->quote(array_keys($uuids)) . ')'
		), true);
		$validUuids = array_values(array_filter($uuids));
		$taken = $validUuids ? array_fill_keys($db->fetchAllColumn(
			'SELECT minecraft_uuid FROM xf_mcn_craftlink_link WHERE minecraft_uuid IN (' . $db->quote($validUuids) . ')'
		), true) : [];

		$inserts = [];
		foreach ($rows AS $row)
		{
			$uuid = $uuids[$row['user_id']];
			if ($uuid === null)
			{
				$result['problems'][] = $this->problem($row, 'invalid');
			}
			else if (isset($duplicates[str_replace('-', '', $uuid)]))
			{
				$result['problems'][] = $this->problem($row, 'duplicate');
			}
			else if (isset($alreadyLinked[$row['user_id']]))
			{
				$result['already']++;
			}
			else if (isset($taken[$uuid]))
			{
				$result['problems'][] = $this->problem($row, 'linked_to_other');
			}
			else
			{
				// A blank or unusable old name stays blank; the pages show "Minecraft account" instead.
				$inserts[] = [
					'user_id' => $row['user_id'],
					'minecraft_uuid' => $uuid,
					'minecraft_name' => MinecraftId::name($row['ncms_username']) ?? '',
					'link_date' => \XF::$time,
				];
			}
		}
		if ($inserts)
		{
			$db->insertBulk('xf_mcn_craftlink_link', $inserts);
			$result['imported'] = count($inserts);
		}

		return $result;
	}

	/** Copies MineSync's group and track mappings. Reads only. Returns how many mappings were added. */
	public function importMappings(): int
	{
		$db = $this->db();
		$sm = $db->getSchemaManager();
		$sources = [
			'group' => ['ncms_group', 'ncms_group_xf_group', 'ncms_group_id', 'mc_group_id'],
			'track' => ['ncms_track', 'ncms_track_xf_group', 'ncms_track_id', 'mc_track_id'],
		];

		$rows = [];
		foreach ($sources AS $type => [$table, $joinTable, $joinColumn, $nameColumn])
		{
			if (!$sm->tableExists($table) || !$sm->tableExists($joinTable))
			{
				continue;
			}
			foreach ($db->fetchAll("
				SELECT source.$nameColumn AS source_name, mapping.xf_group_id
				FROM $table AS source
				INNER JOIN $joinTable AS mapping ON (mapping.$joinColumn = source.id)
			") AS $row)
			{
				$rows[] = [$type, $row['source_name'], $row['xf_group_id']];
			}
		}

		/** @var MappingRepository $mappings */
		$mappings = $this->repository('MinecraftCitiesNetwork\craftlink:MappingRepository');
		return $mappings->addMany($rows);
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
