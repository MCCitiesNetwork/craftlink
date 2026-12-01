<?php

namespace MinecraftCitiesNetwork\craftlink\Job;

use MinecraftCitiesNetwork\craftlink\Service\LinkImporter;
use XF\Job\AbstractJob;

/**
 * Imports the mappings, then the links in batches of 500 users, then saves the report to the data
 * registry. Only the first problems are listed in the report; the total is counted.
 */
class ImportLinks extends AbstractJob
{
	public const BATCH_SIZE = 500;
	public const MAX_LISTED_PROBLEMS = 500;

	protected $defaultData = [
		'last_user_id' => 0,
		'imported' => 0,
		'already' => 0,
		'problem_count' => 0,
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
			$batch = $importer->importBatch($this->data['last_user_id'], self::BATCH_SIZE, $this->data['duplicates']);
			$this->data['last_user_id'] = $batch['last_user_id'];
			$this->data['imported'] += $batch['imported'];
			$this->data['already'] += $batch['already'];
			$this->data['problem_count'] += count($batch['problems']);
			$room = self::MAX_LISTED_PROBLEMS - count($this->data['problems']);
			if ($room > 0)
			{
				$this->data['problems'] = array_merge($this->data['problems'], array_slice($batch['problems'], 0, $room));
			}

			if ($batch['done'])
			{
				\XF::registry()->set(LinkImporter::REPORT_KEY, [
					'imported' => $this->data['imported'],
					'already' => $this->data['already'],
					'mappings' => $this->data['mappings'],
					'problem_count' => $this->data['problem_count'],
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
