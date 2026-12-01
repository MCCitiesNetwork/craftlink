<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use XF\Api\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** api/craftlink/jobs/claim, jobs/{id}/complete and jobs/{id}/fail. See contract/v1. */
class Jobs extends AbstractController
{
	public const LEASE_SECONDS = 60;
	public const DEFAULT_LIMIT = 20;
	public const MAX_LIMIT = 50;

	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertApiScope('craftlink:server');
	}

	// See CraftLink::assertViewingPermissions: game servers must get through on private or closed boards.
	public function assertViewingPermissions($action)
	{
	}

	public function assertBoardActive($action)
	{
	}

	public function actionPostClaim()
	{
		$limit = $this->filter('limit', 'uint');
		$limit = $limit === 0 ? self::DEFAULT_LIMIT : min($limit, self::MAX_LIMIT);

		$rows = $this->getJobRepo()->claim(\XF::apiKey()->api_key_id, $limit, self::LEASE_SECONDS);
		$jobs = array_map(function (array $row)
		{
			$payload = json_decode($row['payload'], true);
			return [
				'id' => (int) $row['job_id'],
				'type' => $row['job_type'],
				'uuid' => $row['minecraft_uuid'],
				'name' => $row['minecraft_name'],
				'payload' => (object) (is_array($payload) ? $payload : []),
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

	public function actionPostFail(ParameterBag $params)
	{
		$reason = $this->filter('reason', 'str');
		if (!$this->getJobRepo()->fail($params->job_id, \XF::apiKey()->api_key_id, $reason))
		{
			return $this->notHeld();
		}

		return $this->apiSuccess();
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
