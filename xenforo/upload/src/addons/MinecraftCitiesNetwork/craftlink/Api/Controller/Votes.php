<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\VoteRepository;

/** api/craftlink/votes/batch. See contract/v1. */
class Votes extends AbstractServerController
{
	public function actionPostBatch()
	{
		$votes = $this->request->get('votes');
		if (!$this->isBatch($votes) || array_filter($votes, fn($vote) => !is_array($vote)))
		{
			return $this->invalidBatch();
		}

		$results = [];
		foreach ($votes AS $vote)
		{
			$results[] = ['id' => is_string($vote['id'] ?? null) ? $vote['id'] : '', 'code' => $this->record($vote)];
		}
		return $this->apiResult(['results' => $results]);
	}

	protected function record(array $vote): ?string
	{
		/** @var VoteRepository $votes */
		$votes = $this->repository('MinecraftCitiesNetwork\craftlink:VoteRepository');
		try
		{
			return $votes->record($vote);
		}
		catch (\Exception $e)
		{
			\XF::logException($e, false, 'CraftLink: could not store a vote: ');
			return 'craftlink_report_failed';
		}
	}
}
