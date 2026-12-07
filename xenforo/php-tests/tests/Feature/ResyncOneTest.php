<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use Tests\TestCase;

/** Resyncing one player, from their account page or a moderator's menu: at most one waits at a time. */
class ResyncOneTest extends TestCase
{
	use UsesDatabaseTransactions;

	private function jobs(): JobRepository
	{
		return \XF::repository('MinecraftCitiesNetwork\craftlink:JobRepository');
	}

	private function assertNotchResyncs(int $count): void
	{
		$this->assertDatabaseCount('xf_mcn_craftlink_job', $count, ['job_type' => 'resync', 'minecraft_uuid' => self::NOTCH]);
	}

	public function test_it_queues_a_resync_for_any_server(): void
	{
		$this->jobs()->queueResync(self::NOTCH, 'Notch');

		$job = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_job');
		$this->assertSame(['resync', self::NOTCH, 'Notch', 0], [$job['job_type'], $job['minecraft_uuid'], $job['minecraft_name'], (int) $job['target_api_key_id']]);
	}

	public function test_a_second_request_while_one_waits_adds_nothing(): void
	{
		$this->jobs()->queueResync(self::NOTCH, 'Notch');
		$this->jobs()->queueResync(self::NOTCH, 'Notch');

		$this->assertNotchResyncs(1);
	}

	public function test_a_resync_a_server_already_holds_does_not_count_as_waiting(): void
	{
		// The server may have read the groups before the change that prompted this request.
		$this->jobs()->take([$this->queueJob('resync')], 900001, 60);

		$this->jobs()->queueResync(self::NOTCH, 'Notch');

		$this->assertNotchResyncs(2);
	}

	public function test_a_failed_resync_does_not_count_as_waiting(): void
	{
		$failed = $this->queueJob('resync');
		\XF::db()->update('xf_mcn_craftlink_job', ['failed' => 1], 'job_id = ?', $failed);

		$this->jobs()->queueResync(self::NOTCH, 'Notch');

		$this->assertNotchResyncs(2);
	}

	public function test_another_players_waiting_resync_does_not_count(): void
	{
		$this->jobs()->queueResync(self::JEB, 'jeb_');

		$this->jobs()->queueResync(self::NOTCH, 'Notch');

		$this->assertNotchResyncs(1);
	}
}
