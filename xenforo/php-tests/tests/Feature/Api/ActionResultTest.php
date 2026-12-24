<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use PHPUnit\Framework\Attributes\DataProvider;
use Tests\TestCase;
use XF\Entity\User;

/** Handing staff actions to game servers, and storing what they answer. */
class ActionResultTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const TYPES = ['linked', 'unlinked', 'resync', 'punishment_action', 'deportation_action'];
	private const LIFTED = ['code' => 'done', 'reason' => null, 'warnings' => [], 'punishment' => ['reason' => 'Griefing', 'ends_at' => null, 'lifted' => true]];

	private int $start;
	private User $staff;

	protected function setUp(): void
	{
		parent::setUp();
		$this->start = \XF::$time;
		$this->serverCanAct();
		$this->staff = $this->staff(['liftPunishments', 'changePunishmentReason', 'changePunishmentEnd']);
	}

	protected function tearDown(): void
	{
		\XF::$time = $this->start;
		parent::tearDown();
	}

	private function actions(): ActionRepository
	{
		return \XF::repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
	}

	/** Asks for this, has server A claim it, and returns the job's ID. */
	private function claimed(int $id, string $action = 'lift', array $changes = []): int
	{
		$job = $this->actions()->request($this->staff, $this->freshPunishment($id), $action, $changes)->job_id;
		$this->actingAsServer();
		$this->assertSame([$job], $this->claimIds(self::TYPES));
		return $job;
	}

	private function claimIds(?array $types): array
	{
		return array_column($this->apiBody($this->api('POST', 'jobs/claim', $types === null ? [] : ['types' => $types]))['jobs'], 'id');
	}

	private function answer(int $job, array $result): void
	{
		$this->assertSame(['success' => true], $this->apiBody($this->api('POST', "jobs/$job/result", $result)));
	}

	private function actionState(int $job): string
	{
		return $this->dbValue('SELECT state FROM xf_mcn_craftlink_action WHERE job_id = ?', $job);
	}

	public function test_an_old_plugin_never_gets_an_action(): void
	{
		$this->storedPunishment(1);
		$this->actions()->request($this->staff, $this->freshPunishment(1), 'lift', []);
		$link = $this->queueJob('linked');
		$this->actingAsServer();

		$this->assertSame([$link], $this->claimIds(null));
		$this->assertSame([], $this->claimIds(['linked', 'deportation_action', 'something_new']));
	}

	public function test_types_must_be_a_list_of_strings(): void
	{
		$this->actingAsServer();
		foreach (['linked', ['a' => 'linked'], [1]] AS $types)
		{
			$this->assertApiError($this->api('POST', 'jobs/claim', ['types' => $types]), 400, 'craftlink_invalid_batch');
		}
	}

	public function test_actions_come_before_a_long_queue(): void
	{
		for ($i = 0; $i < 60; $i++)
		{
			$this->queueJob('resync');
		}
		$this->storedPunishment(1);
		$job = $this->actions()->request($this->staff, $this->freshPunishment(1), 'lift', [])->job_id;
		$this->actingAsServer();

		$ids = $this->claimIds(self::TYPES);
		$this->assertCount(20, $ids);
		$this->assertContains($job, $ids);
	}

	public function test_a_lift_credits_the_forum_account(): void
	{
		$this->linkUser($this->staff, self::JEB, 'jeb_');
		$this->storedPunishment(1);
		$job = $this->claimed(1);
		$this->assertFalse($this->freshPunishment(1)->is_lifted, 'only an answer changes it');

		$this->answer($job, self::LIFTED);

		$punishment = $this->freshPunishment(1);
		$this->assertSame(['lifted', \XF::$time, $this->staff->user_id, 'cl_staff', self::JEB, 'jeb_'], [$punishment->getState(), $punishment->lifted_date,
			$punishment->lifted_by_user_id, $punishment->lifted_by_username, $punishment->lifted_by_uuid, $punishment->lifted_by_name]);
		$this->assertDatabaseHas('xf_mcn_craftlink_action', ['job_id' => $job, 'state' => 'done', 'api_key_id' => 900001, 'finish_date' => \XF::$time]);
		$this->assertDatabaseMissing('xf_mcn_craftlink_job', ['job_id' => $job]);
	}

	public function test_a_slightly_older_report_does_not_reopen_it(): void
	{
		$this->storedPunishment(1);
		$this->answer($this->claimed(1), self::LIFTED);

		\XF::$time += 60;
		$punishment = $this->storedPunishment(1);

		$this->assertSame(['lifted', 'cl_staff'], [$punishment->getState(), $punishment->lifted_by_username]);
	}

	public function test_a_reopened_punishment_forgets_the_forum_account(): void
	{
		$this->storedPunishment(1);
		$this->answer($this->claimed(1), self::LIFTED);

		\XF::$time += 301;
		$punishment = $this->storedPunishment(1);

		$this->assertSame(['active', 0, ''], [$punishment->getState(), $punishment->lifted_by_user_id, $punishment->lifted_by_username]);
	}

	public function test_a_repeat_after_a_lost_answer_credits_nobody(): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1);

		$this->answer($job, ['code' => 'already_lifted'] + self::LIFTED);

		$punishment = $this->freshPunishment(1);
		$this->assertSame(['lifted', 0, 0, ''], [$punishment->getState(), $punishment->lifted_date, $punishment->lifted_by_user_id, $punishment->lifted_by_username]);
		$this->assertSame('already', $this->actionState($job));
	}

	public function test_a_change_stores_what_the_server_returned(): void
	{
		$century = \XF::$time + 100 * 365 * 86400;
		$this->storedPunishment(1);
		$job = $this->claimed(1, 'change', ['reason' => 'Other', 'end_date' => $century]);

		$this->answer($job, ['code' => 'done', 'reason' => null, 'warnings' => ['mute_not_updated', 'from_the_future'],
			'punishment' => ['reason' => 'Other', 'ends_at' => $century, 'lifted' => false]]);

		$punishment = $this->freshPunishment(1);
		$this->assertSame(['active', 'Other', $century], [$punishment->getState(), $punishment->reason, $punishment->end_date]);
		$this->assertDatabaseHas('xf_mcn_craftlink_action', ['job_id' => $job, 'state' => 'done', 'warnings' => 'mute_not_updated,other', 'reason' => 'Griefing', 'end_date' => 0]);
	}

	public function test_a_refusal_changes_nothing_but_the_log(): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1, 'change', ['reason' => 'Other']);

		$this->answer($job, self::sample('jobs-result.gone.request.json'));

		$this->assertSame(['active', 'Griefing', null], [$this->freshPunishment(1)->getState(), $this->freshPunishment(1)->reason, $this->freshPunishment(1)->getPendingAction()]);
		$this->assertDatabaseHas('xf_mcn_craftlink_action', ['job_id' => $job, 'state' => 'refused', 'refusal' => 'not_found']);
	}

	public function test_after_15_minutes_it_is_unconfirmed_and_no_longer_handed_out(): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1);

		\XF::$time += 899;
		$this->assertSame([$job], $this->claimIds(self::TYPES), 'its lease ran out, so it is offered again');
		\XF::$time += 61;
		$this->assertSame([], $this->claimIds(self::TYPES));
		$this->assertSame('unconfirmed', $this->actionState($job));
	}

	public function test_a_late_answer_still_counts(): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1);
		\XF::$time += 1200;
		$this->actions()->expire();
		$this->assertSame('unconfirmed', $this->actionState($job));

		$this->answer($job, self::LIFTED);

		$this->assertSame('done', $this->actionState($job));
		$this->assertSame('cl_staff', $this->freshPunishment(1)->lifted_by_username);
	}

	public function test_an_answer_counts_once(): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1);
		$this->answer($job, self::LIFTED);

		$this->assertApiError($this->api('POST', "jobs/$job/result", self::sample('jobs-result.gone.request.json')), 404, 'craftlink_job_not_held');
		$this->assertSame('done', $this->actionState($job));
	}

	public function test_another_server_cannot_answer(): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1);
		$this->actingAsServer(900002);

		$this->assertApiError($this->api('POST', "jobs/$job/result", self::LIFTED), 404, 'craftlink_job_not_held');
		$this->assertSame('pending', $this->actionState($job));
	}

	public function test_a_link_job_takes_no_result(): void
	{
		$job = $this->queueJob('linked');
		$this->actingAsServer();
		$this->claimIds(null);

		$this->assertApiError($this->api('POST', "jobs/$job/result", self::LIFTED), 404, 'craftlink_job_not_held');
	}

	public static function malformed(): array
	{
		return [
			'no code' => [['code' => null]],
			'an unknown code' => [['code' => 'maybe']],
			'refused without a reason' => [['code' => 'refused']],
			'warnings that are no list' => [['warnings' => 'other']],
			'a punishment without its state' => [['punishment' => ['reason' => 'x', 'ends_at' => null]]],
			'an end of 0' => [['punishment' => ['reason' => 'x', 'ends_at' => 0, 'lifted' => false]]],
		];
	}

	#[DataProvider('malformed')]
	public function test_a_malformed_result_is_refused(array $changes): void
	{
		$this->storedPunishment(1);
		$job = $this->claimed(1);

		$this->assertApiError($this->api('POST', "jobs/$job/result", $changes + self::LIFTED), 400, 'craftlink_invalid_result');
		$this->assertSame('pending', $this->actionState($job));
	}

	public function test_a_status_report_says_what_the_server_can_do(): void
	{
		$this->actingAsServer(900003);
		$status = self::sample('servers-status.actions.request.json');
		$stored = fn() => $this->dbValue('SELECT actions FROM xf_mcn_craftlink_server WHERE api_key_id = 900003');

		$this->api('POST', 'servers/status', ['actions' => ['deportation', 'something_new', 'punishment']] + $status);
		$this->assertSame('punishment,deportation', $stored());
		$this->api('POST', 'servers/status', self::sample('servers-status.request.json'));
		$this->assertSame('', $stored());
		$this->assertApiError($this->api('POST', 'servers/status', ['actions' => 'punishment'] + $status), 400, 'craftlink_invalid_status');
	}

	public function test_a_shortened_reason_does_not_replace_the_whole_one(): void
	{
		$whole = str_repeat('a', 171) . '🔥 and more of it';
		foreach ([str_repeat('b', 200) => str_repeat('b', 172) . '…', $whole => str_repeat('a', 171) . '…'] AS $long => $short)
		{
			$id = strlen($long);
			$this->storedPunishment($id, ['type' => 'deportation', 'reason' => $long]);
			$this->assertSame($long, $this->storedPunishment($id, ['type' => 'deportation', 'reason' => $short, 'lifted' => true])->reason);
		}
		$this->storedPunishment(5, ['type' => 'deportation', 'reason' => str_repeat('b', 200)]);
		$this->assertSame('Changed…', $this->storedPunishment(5, ['type' => 'deportation', 'reason' => 'Changed…'])->reason);
	}
}
