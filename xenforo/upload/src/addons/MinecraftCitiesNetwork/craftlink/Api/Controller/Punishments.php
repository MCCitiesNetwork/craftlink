<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;

/** api/craftlink/punishments/batch: a game server sends punishments. See contract/v1. */
class Punishments extends AbstractServerController
{
	/** Stores each punishment on its own, so one that is refused or fails holds up no other. */
	public function actionPostBatch()
	{
		$source = $this->assertSourceInput();
		$this->assertInstanceInput();
		$punishments = $this->request->get('punishments', []);
		if (!$this->isShortList($punishments) || array_filter($punishments, fn($item) => !is_array($item)) || !$punishments)
		{
			return $this->malformed();
		}

		$results = [];
		foreach ($punishments AS $item)
		{
			$results[] = ['id' => is_int($item['id'] ?? null) ? $item['id'] : 0, 'code' => $this->store($source, $item, true)];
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

	protected function getPunishmentRepo(): PunishmentRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
	}
}
