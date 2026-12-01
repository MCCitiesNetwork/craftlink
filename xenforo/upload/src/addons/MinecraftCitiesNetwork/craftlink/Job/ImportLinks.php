<?php

namespace MinecraftCitiesNetwork\craftlink\Job;

use MinecraftCitiesNetwork\craftlink\Service\LinkImporter;
use XF\Job\AbstractJob;

/** Imports the mappings, then the links in batches of 500 users, then saves the report to the data registry. */
class ImportLinks extends AbstractJob
{
	public const BATCH_SIZE = 500;

	protected $defaultData = [
		'last_user_id' => 0,
		'imported' => 0,
		'already' => 0,
		'problems' => [],
		'duplicates' => null,
		'mappings' => null,
	];

	public function run($maxRunTime)
	{
		$start = microtime(true);

		if (!LinkImporter::hasOldData())
		{
			return $this->complete();
		}

		/** @var LinkImporter $importer */
		$importer = $this->app->service('MinecraftCitiesNetwork\craftlink:LinkImporter');
		if ($this->data['mappings'] === null)
		{
			$this->data['mappings'] = $importer->importMappings();
		}
		if ($this->data['duplicates'] === null)
		{
			$this->data['duplicates'] = $importer->duplicateKeys();
		}

		do
		{
			$result = $importer->importBatch(
				$this->data['last_user_id'], self::BATCH_SIZE, $this->data['duplicates'], $this->data
			);
			$this->data['last_user_id'] = $result['last_user_id'];

			if ($result['done'])
			{
				\XF::registry()->set(LinkImporter::REPORT_KEY, [
					'imported' => $this->data['imported'],
					'already' => $this->data['already'],
					'mappings' => $this->data['mappings'],
					'problems' => $this->data['problems'],
					'date' => \XF::$time,
				]);
				return $this->complete();
			}
		}
		while (microtime(true) - $start < $maxRunTime);

		return $this->resume();
	}

	public function getStatusMessage()
	{
		return \XF::phrase('mcn_craftlink_importing');
	}

	public function canCancel()
	{
		return false;
	}

	public function canTriggerByChoice()
	{
		return false;
	}
}
