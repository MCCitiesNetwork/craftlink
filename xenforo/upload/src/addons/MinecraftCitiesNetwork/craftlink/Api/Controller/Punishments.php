<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentSyncRepository;

/** api/craftlink/punishments/lease, punishments/open and punishments/batch: game servers send punishments. See contract/v1. */
class Punishments extends AbstractServerController
{
	/** Asks for the lease on a source, or renews it. */
	public function actionPostLease()
	{
		$source = $this->assertSourceInput();
		$instanceId = $this->assertInstanceInput();
		$labels = $this->request->get('labels');
		if (!$this->isShortList($labels) || array_filter($labels, fn($label) => !is_string($label) || !preg_match('/^[a-z_]{1,25}$/', $label)))
		{
			return $this->malformed();
		}

		return $this->apiResult($this->getSyncRepo()->lease($source, \XF::apiKey()->api_key_id, $instanceId, $labels));
	}

	/** Lists the punishments the forum holds as open, a page at a time. */
	public function actionGetOpen()
	{
		return $this->apiResult($this->getPunishmentRepo()->open($this->assertSourceInput(), $this->filter('after', 'uint')));
	}

	/**
	 * Stores each punishment on its own, so one that is refused or fails holds up no other. Only the
	 * server holding the lease may also remove punishments, move the cursor or end a read.
	 */
	public function actionPostBatch()
	{
		$source = $this->assertSourceInput();
		$instanceId = $this->assertInstanceInput();
		$punishments = $this->request->get('punishments', null) ?? [];
		$removed = $this->request->get('removed', null) ?? [];
		$cursor = $this->request->get('cursor', null);
		$historyEnd = $this->request->get('history_end', null) ?? false;
		if (!$this->isShortList($punishments) || array_filter($punishments, fn($item) => !is_array($item))
			|| !$this->isShortList($removed) || array_filter($removed, fn($id) => !$this->isId($id))
			|| $cursor !== null && !$this->isCursor($cursor) || !is_bool($historyEnd)
			|| !$punishments && !$removed && !$cursor && !$historyEnd)
		{
			return $this->malformed();
		}

		$sync = $this->getSyncRepo();
		$keyId = \XF::apiKey()->api_key_id;
		$holds = $sync->holds($source, $keyId, $instanceId);
		if (!$holds && ($removed || $cursor || $historyEnd))
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_lease_not_held'), 'craftlink_lease_not_held', null, 409);
		}

		$results = [];
		foreach ($punishments AS $item)
		{
			$results[] = ['id' => $this->isId($item['id'] ?? null) ? $item['id'] : 0, 'code' => $this->store($source, $item, $holds)];
		}
		$this->getPunishmentRepo()->remove($source, $removed);
		// A punishment that failed to store must neither be passed by the cursor nor be deleted as missing.
		$allStored = !in_array('craftlink_report_failed', array_column($results, 'code'), true);
		if ($cursor && $allStored)
		{
			$sync->moveCursor($source, $keyId, $instanceId, $cursor['started_at'], $cursor['id']);
		}
		if ($historyEnd && $allStored)
		{
			$sync->finishFullRead($source, $keyId, $instanceId);
		}

		return $this->apiResult(['results' => $results]);
	}

	protected function store(string $source, array $item, bool $fromHolder): ?string
	{
		try
		{
			return $this->getPunishmentRepo()->store($source, $item, $fromHolder);
		}
		catch (\Exception $e)
		{
			\XF::logException($e, false, 'CraftLink: could not store a punishment: ');
			return 'craftlink_report_failed';
		}
	}

	/** Whether the value is a list of up to MAX_BATCH items. Unlike isBatch(), an empty one is fine. */
	protected function isShortList($value): bool
	{
		return is_array($value) && count($value) <= self::MAX_BATCH && array_values($value) === $value;
	}

	protected function isId($value): bool
	{
		return is_int($value) && $value >= 1;
	}

	protected function isCursor($value): bool
	{
		return is_array($value) && $this->isId($value['started_at'] ?? null) && $value['started_at'] <= PunishmentRepository::MAX_DATE && $this->isId($value['id'] ?? null);
	}

	protected function assertSourceInput(): string
	{
		$source = $this->request->get('source');
		if (!in_array($source, PunishmentRepository::SOURCES, true))
		{
			throw $this->exception($this->malformed());
		}
		return $source;
	}

	protected function assertInstanceInput(): string
	{
		$instance = $this->request->get('instance_id');
		$instanceId = is_string($instance) ? MinecraftId::uuid($instance) : null;
		if ($instanceId === null)
		{
			throw $this->exception($this->malformed());
		}
		return $instanceId;
	}

	protected function malformed()
	{
		return $this->apiError(\XF::phrase('mcn_craftlink_invalid_punishments'), 'craftlink_invalid_batch', null, 400);
	}

	protected function getSyncRepo(): PunishmentSyncRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentSyncRepository');
	}

	protected function getPunishmentRepo(): PunishmentRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
	}
}
