<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use XF\Mvc\ParameterBag;

/** api/craftlink/jobs/claim, jobs/{id}/complete, jobs/complete-batch, jobs/{id}/fail and jobs/{id}/result. See contract/v1. */
class Jobs extends AbstractServerController
{
	public const LEASE_SECONDS = 60;
	public const DEFAULT_LIMIT = 20;
	public const MAX_LIMIT = self::MAX_BATCH;

	public function actionPostClaim()
	{
		$limit = $this->filter('limit', 'uint');
		$limit = $limit === 0 ? self::DEFAULT_LIMIT : min($limit, self::MAX_LIMIT);

		// Left out by plugins from before staff actions, which must not get one.
		$types = $this->request->get('types', JobRepository::DEFAULT_TYPES);
		if (!$this->isStringList($types))
		{
			return $this->invalidBatch();
		}

		$rows = $this->getJobRepo()->claim(\XF::apiKey()->api_key_id, $limit, self::LEASE_SECONDS, $types);
		$jobs = array_map(function (array $row)
		{
			// Objects stay objects, so an empty one inside it isn't sent as a list.
			$payload = json_decode($row['payload']);
			return [
				'id' => (int) $row['job_id'],
				'type' => $row['job_type'],
				'uuid' => $row['minecraft_uuid'],
				'name' => $row['minecraft_name'],
				'payload' => is_object($payload) ? $payload : (object) [],
			];
		}, $rows);

		return $this->apiResult(['jobs' => $jobs, 'lease_seconds' => self::LEASE_SECONDS]);
	}

	public function actionPostComplete(ParameterBag $params)
	{
		if (!$this->getJobRepo()->complete($params->job_id, \XF::apiKey()->api_key_id))
		{
			return $this->notHeld();
		}

		return $this->apiSuccess();
	}

	/** Completes the listed jobs this server holds, and ignores the rest, as complete does one at a time. */
	public function actionPostCompleteBatch()
	{
		$ids = $this->request->get('ids');
		if (!$this->isBatch($ids) || array_filter($ids, fn($id) => !is_int($id) || $id < 1))
		{
			return $this->invalidBatch();
		}

		$this->getJobRepo()->completeAll($ids, \XF::apiKey()->api_key_id);

		return $this->apiSuccess();
	}

	public function actionPostFail(ParameterBag $params)
	{
		$reason = $this->filter('reason', 'str');
		if (!$this->getJobRepo()->fail($params->job_id, \XF::apiKey()->api_key_id, $reason))
		{
			return $this->notHeld();
		}

		return $this->apiSuccess();
	}

	/** The final answer to a staff action. */
	public function actionPostResult(ParameterBag $params)
	{
		$result = $this->resultInput();
		if ($result === null)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_result'), 'craftlink_invalid_result', null, 400);
		}

		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		if (!$actions->finish($params->job_id, \XF::apiKey()->api_key_id, $result))
		{
			return $this->notHeld();
		}

		return $this->apiSuccess();
	}

	/** The answer in the request, with only refusals and warnings the forum knows, or null when malformed. */
	protected function resultInput(): ?array
	{
		$code = $this->request->get('code');
		$reason = $this->request->get('reason');
		$warnings = $this->request->get('warnings', []);
		$punishment = $this->request->get('punishment');
		$ends = is_array($punishment) ? $punishment['ends_at'] ?? null : null;
		if (!in_array($code, ['done', 'already_lifted', 'refused'], true)
			|| ($code === 'refused' && !is_string($reason))
			|| !$this->isStringList($warnings)
			|| ($punishment !== null && (!is_array($punishment) || !is_string($punishment['reason'] ?? null) || !is_bool($punishment['lifted'] ?? null)))
			|| ($ends !== null && (!is_int($ends) || $ends < 1)))
		{
			return null;
		}

		return [
			'code' => $code,
			'reason' => in_array($reason, ActionRepository::REFUSALS, true) ? $reason : 'failed',
			'warnings' => array_values(array_unique(array_map(fn($w) => in_array($w, ActionRepository::WARNINGS, true) ? $w : 'other', $warnings))),
			'punishment' => $punishment === null ? null
				: ['reason' => $this->app()->inputFilterer()->filter($punishment['reason'], 'str'), 'ends_at' => $ends, 'lifted' => $punishment['lifted']],
		];
	}

	protected function notHeld()
	{
		return $this->apiError(\XF::phrase('mcn_craftlink_job_not_held'), 'craftlink_job_not_held', null, 404);
	}

	protected function getJobRepo(): JobRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
	}
}
