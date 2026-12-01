<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use XF\Service\AbstractService;

/**
 * Copies links from the old MineSync add-on (its xf_user.ncms_uuid and ncms_username columns).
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
