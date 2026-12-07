<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Cron\CleanUp;
use Tests\TestCase;

/** The job queue: claiming, leases, completing and failing. Two servers racing is in dev/e2e/api_http.spec.js. */
class JobsTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const A = 900001;
	private const B = 900002;

	public function test_a_server_gets_untargeted_jobs_and_its_own_for_a_60_second_lease(): void
	{
		$any = $this->queueJob('linked', 0, null, ['forum_user_id' => 1, 'forum_username' => 'admin']);
		$this->queueJob('linked', self::B);
		$forA = $this->queueJob('unlinked', self::A);
		$this->actingAsServer(self::A);

		$body = $this->claim();

		$this->assertSame([$any, $forA], array_column($body['jobs'], 'id'));
		$this->assertSame(60, $body['lease_seconds']);
		$this->assertSame(['id', 'name', 'payload', 'type', 'uuid'], $this->sortedKeys($body['jobs'][0]));
		$this->assertSame(['forum_user_id' => 1, 'forum_username' => 'admin'], $body['jobs'][0]['payload']);
		$this->assertSame(2, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE claimed_by = ? AND claimed_until = ?',
			[self::A, \XF::$time + 60]));
	}

	public function test_another_server_gets_only_its_own_job_while_one_holds_the_rest(): void
	{
		$this->queueJob('linked');
		$forB = $this->queueJob('linked', self::B);
		$this->actingAsServer(self::A);
		$this->claim();

		$this->actingAsServer(self::B);

		$this->assertSame([$forB], array_column($this->claim()['jobs'], 'id'));
	}

	public function test_completing_deletes_the_job_but_only_for_its_holder(): void
	{
		$job = $this->queueJob('linked');
		$this->actingAsServer(self::A);
		$this->claim();

		$this->actingAsServer(self::B);
		$this->assertApiError($this->api('POST', "jobs/$job/complete"), 404, 'craftlink_job_not_held');

		$this->actingAsServer(self::A);
		$this->assertSame(['success' => true], $this->apiBody($this->api('POST', "jobs/$job/complete")));
		$this->assertDatabaseMissing('xf_mcn_craftlink_job', ['job_id' => $job]);
	}

	public function test_completing_a_batch_deletes_the_jobs_this_server_holds_and_ignores_the_rest(): void
	{
		$mine = [$this->queueJob('linked'), $this->queueJob('resync')];
		$theirs = $this->queueJob('linked', self::B);
		$this->actingAsServer(self::A);
		$this->claim();
		$this->actingAsServer(self::B);
		$this->claim();
		$this->actingAsServer(self::A);

		$body = $this->apiBody($this->api('POST', 'jobs/complete-batch', ['ids' => [...$mine, $theirs, 999999]]));

		$this->assertSame(['success' => true], $body);
		$this->assertSame([$theirs], array_map('intval', \XF::db()->fetchAllColumn('SELECT job_id FROM xf_mcn_craftlink_job')));
	}

	public function test_a_batch_of_ids_must_be_a_list_of_1_to_50(): void
	{
		$this->actingAsServer(self::A);

		foreach ([[], range(1, 51), 'abc', ['x'], ['id' => 1]] AS $ids)
		{
			$this->assertApiError($this->api('POST', 'jobs/complete-batch', ['ids' => $ids]), 400, 'craftlink_invalid_batch');
		}
		$this->assertApiError($this->api('POST', 'jobs/complete-batch'), 400, 'craftlink_invalid_batch');
	}

	public function test_failing_releases_the_job_and_counts_the_attempt(): void
	{
		$job = $this->queueJob('linked');
		$this->actingAsServer(self::A);
		$this->claim();

		$this->apiBody($this->api('POST', "jobs/$job/fail", ['reason' => 'boom']));

		$this->assertDatabaseHas('xf_mcn_craftlink_job', ['job_id' => $job, 'attempts' => 1, 'claimed_until' => 0]);
		$this->assertSame([$job], array_column($this->claim()['jobs'], 'id'));
	}

	public function test_the_tenth_failure_marks_the_job_failed_logs_it_and_it_is_never_claimed(): void
	{
		$this->fakesErrors();
		$job = $this->queueJob('linked');
		$this->actingAsServer(self::A);
		$this->claim();
		\XF::db()->update('xf_mcn_craftlink_job', ['attempts' => 9], 'job_id = ?', $job);

		$this->api('POST', "jobs/$job/fail", ['reason' => 'boom']);

		$this->assertDatabaseHas('xf_mcn_craftlink_job', ['job_id' => $job, 'failed' => 1]);
		$this->assertErrorLogged("CraftLink job $job (linked) failed 10 times: boom");
		$this->assertSame([], $this->claim()['jobs']);
	}

	public function test_a_server_may_still_complete_a_job_after_its_lease_ran_out(): void
	{
		$job = $this->queueJob('linked');
		$this->actingAsServer(self::A);
		$this->claim();
		\XF::db()->update('xf_mcn_craftlink_job', ['claimed_until' => \XF::$time - 1], 'job_id = ?', $job);

		$this->apiBody($this->api('POST', "jobs/$job/complete"));
	}

	public function test_an_expired_lease_is_claimed_again_and_the_old_holder_loses_it(): void
	{
		$job = $this->queueJob('linked');
		$this->actingAsServer(self::A);
		$this->claim();
		\XF::db()->update('xf_mcn_craftlink_job', ['claimed_until' => \XF::$time - 1], 'job_id = ?', $job);

		$this->actingAsServer(self::B);
		$this->assertSame([$job], array_column($this->claim()['jobs'], 'id'));

		$this->actingAsServer(self::A);
		$this->assertApiError($this->api('POST', "jobs/$job/complete"), 404, 'craftlink_job_not_held');
	}

	public function test_two_claims_with_one_key_in_the_same_second_never_get_the_same_job(): void
	{
		// Two servers sharing a key both picked the same candidates; only the first update takes them.
		$jobs = [$this->queueJob('linked'), $this->queueJob('linked')];
		$repository = \XF::repository('MinecraftCitiesNetwork\craftlink:JobRepository');

		$first = $repository->take($jobs, self::A, 60);
		$second = $repository->take($jobs, self::A, 60);

		$this->assertSame($jobs, array_map('intval', array_column($first, 'job_id')));
		$this->assertSame([], $second);
	}

	public function test_a_claim_takes_at_most_50_and_20_by_default(): void
	{
		for ($i = 0; $i < 80; $i++)
		{
			$this->queueJob('linked');
		}
		$this->actingAsServer(self::A);

		$this->assertCount(50, $this->claim(999)['jobs']);
		$this->assertCount(20, $this->apiBody($this->api('POST', 'jobs/claim'))['jobs']);
	}

	public function test_cleanup_removes_expired_codes_and_failed_jobs_older_than_30_days(): void
	{
		$db = \XF::db();
		foreach (['expired' => \XF::$time - 1, 'live' => \XF::$time + 600] AS $code => $expiry)
		{
			$db->insert('xf_mcn_craftlink_link_code', ['code' => str_pad($code, 32, 'x'), 'minecraft_uuid' => "$code-uuid",
				'minecraft_name' => 'p', 'api_key_id' => 0, 'expiry_date' => $expiry]);
		}
		$old = $this->queueJob('linked', 0, \XF::$time - 31 * 86400);
		$recent = $this->queueJob('linked');
		$stale = $this->queueJob('linked', 0, \XF::$time - 31 * 86400);
		$db->update('xf_mcn_craftlink_job', ['failed' => 1], 'job_id IN (' . $db->quote([$old, $recent]) . ')');

		CleanUp::run();

		$this->assertSame([str_pad('live', 32, 'x')],
			$db->fetchAllColumn("SELECT code FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid IN ('expired-uuid', 'live-uuid')"));
		$this->assertSame([$recent, $stale], array_map('intval', $db->fetchAllColumn('SELECT job_id FROM xf_mcn_craftlink_job ORDER BY job_id')));
	}

	private function claim(int $limit = 20): array
	{
		return $this->apiBody($this->api('POST', 'jobs/claim', ['limit' => $limit]));
	}

	private function sortedKeys(array $row): array
	{
		$keys = array_keys($row);
		sort($keys);
		return $keys;
	}
}
