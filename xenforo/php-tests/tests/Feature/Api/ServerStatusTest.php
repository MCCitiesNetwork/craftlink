<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Repository\ServerRepository;
use Tests\TestCase;

/** POST servers/status: the latest report per API key, and a warning when two servers share a key. */
class ServerStatusTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const A = '5b4c7f0e-2d2a-4f8e-9a51-3c1e7b2f6d90';
	private const B = '0f8e2a4c-6b1d-4e3f-8a7c-9d5b3e1f2a60';
	private const C = '7a6b5c4d-3e2f-4a1b-9c8d-7e6f5a4b3c2d';

	private int $start;

	protected function setUp(): void
	{
		parent::setUp();
		$this->start = \XF::$time;
	}

	protected function tearDown(): void
	{
		\XF::$time = $this->start;
		parent::tearDown();
	}

	public function test_a_report_is_stored_and_a_later_one_replaces_it(): void
	{
		$key = $this->actingAsServer();

		$this->assertSame(['success' => true, 'shared_key' => false],
			$this->apiBody($this->api('POST', 'servers/status', ['players_online' => 12, 'players_max' => 100])));
		$this->assertDatabaseHas('xf_mcn_craftlink_server',
			['api_key_id' => $key->api_key_id, 'players_online' => 12, 'players_max' => 100]);

		$this->api('POST', 'servers/status', ['players_online' => 3, 'players_max' => 100]);
		$this->assertDatabaseHas('xf_mcn_craftlink_server', ['api_key_id' => $key->api_key_id, 'players_online' => 3]);
		$this->assertDatabaseCount('xf_mcn_craftlink_server', 1, ['api_key_id' => $key->api_key_id]);
	}

	public function test_a_negative_count_is_refused(): void
	{
		$this->actingAsServer();

		$this->assertApiError($this->api('POST', 'servers/status', ['players_online' => -1, 'players_max' => 100]),
			400, 'craftlink_invalid_status');
	}

	public function test_a_count_that_is_not_a_number_is_refused(): void
	{
		$this->actingAsServer();

		$this->assertApiError($this->api('POST', 'servers/status', ['players_online' => 'lots', 'players_max' => 100]),
			400, 'craftlink_invalid_status');
	}

	public function test_a_key_without_the_scope_is_refused(): void
	{
		$this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false, 'scopes' => []]);

		$this->assertApiError($this->api('POST', 'servers/status', ['players_online' => 1, 'players_max' => 1]),
			403, 'missing_scope');
		$this->assertDatabaseCount('xf_mcn_craftlink_server', 0);
	}

	public function test_an_instance_id_that_is_not_a_uuid_is_refused(): void
	{
		$this->actingAsServer();

		$this->assertApiError($this->api('POST', 'servers/status',
			['players_online' => 1, 'players_max' => 1, 'instance_id' => 'server-one']), 400, 'craftlink_invalid_status');
	}

	public function test_a_server_that_restarts_is_never_flagged(): void
	{
		$this->actingAsServer();

		// The old instance's last report, then the new one's, each 30 seconds apart.
		$this->assertSame([false, false, false, false],
			[$this->reportAt(0, self::A), $this->reportAt(30, self::A), $this->reportAt(40, self::B), $this->reportAt(70, self::B)]);
	}

	public function test_two_servers_on_one_key_are_flagged_and_logged_once(): void
	{
		$this->fakesErrors();
		$key = $this->actingAsServer();

		$this->assertFalse($this->reportAt(0, self::A));
		$this->assertFalse($this->reportAt(5, self::B), 'B could be A restarted');
		$this->assertTrue($this->reportAt(30, self::A), 'A is still there after B started');
		$this->assertTrue($this->reportAt(35, self::B));
		$this->assertTrue($this->reportAt(60, self::A));

		$this->assertCount(1, $this->getErrors());
		$this->assertErrorLogged("CraftLink: more than one game server reports with the API key \"Test server A\" "
			. "(ID $key->api_key_id). Give each server its own key, or they may run each other's jobs.");
	}

	public function test_a_server_reporting_twice_between_the_others_reports_stays_flagged(): void
	{
		$this->fakesErrors();
		$this->actingAsServer();
		$this->reportAt(0, self::A);
		$this->reportAt(5, self::B);
		$this->reportAt(30, self::A);

		// A's player count changed, so it reports again before B's next heartbeat.
		$this->assertTrue($this->reportAt(40, self::A));
		$this->assertCount(1, $this->getErrors());
	}

	public function test_three_servers_taking_turns_on_one_key_are_each_flagged(): void
	{
		$this->fakesErrors();
		$this->actingAsServer();
		$this->reportAt(0, self::A);
		$this->reportAt(1, self::B);
		$this->reportAt(2, self::C);

		$this->assertSame([true, true, true],
			[$this->reportAt(30, self::A), $this->reportAt(31, self::B), $this->reportAt(32, self::C)]);
	}

	public function test_the_flag_clears_once_the_other_server_stops(): void
	{
		$this->fakesErrors();
		$this->actingAsServer();
		$this->reportAt(0, self::A);
		$this->reportAt(5, self::B);
		$this->reportAt(30, self::A);
		$this->reportAt(35, self::B);
		$this->reportAt(60, self::A);

		// B stopped at 35. The flag holds for a while after it was last seen, then clears.
		$hold = ServerRepository::SHARED_KEY_HOLD_SECONDS;
		$this->assertSame([true, false], [$this->reportAt(60 + $hold, self::A), $this->reportAt(61 + $hold, self::A)]);
	}

	public function test_a_shared_key_is_logged_again_only_after_a_quiet_spell(): void
	{
		$this->fakesErrors();
		$this->actingAsServer();
		$this->reportAt(0, self::A);
		$this->reportAt(5, self::B);
		$this->reportAt(30, self::A);
		$quiet = 30 + 2 * ServerRepository::SHARED_KEY_WINDOW_SECONDS;
		$this->reportAt($quiet, self::A);
		$this->reportAt($quiet + 5, self::B);
		$this->reportAt($quiet + 30, self::A);

		$this->assertCount(2, $this->getErrors());
	}

	public function test_other_keys_are_not_affected(): void
	{
		$this->actingAsServer(900001);
		$this->reportAt(0, self::A);
		$this->actingAsServer(900002, 'Test server B');
		$this->reportAt(5, self::B);
		$this->actingAsServer(900001);

		$this->assertFalse($this->reportAt(30, self::A));
	}

	public function test_old_instances_are_forgotten(): void
	{
		$key = $this->actingAsServer();
		$this->reportAt(0, self::A);
		$this->reportAt(1 + ServerRepository::SHARED_KEY_WINDOW_SECONDS, self::B);

		$this->assertSame([self::B], \XF::db()->fetchAllColumn(
			'SELECT instance_id FROM xf_mcn_craftlink_server_instance WHERE api_key_id = ?', $key->api_key_id));
	}

	/** Reports as this instance $seconds after the test started; returns the reply's shared_key. */
	private function reportAt(int $seconds, string $instance): bool
	{
		\XF::$time = $this->start + $seconds;
		$body = $this->apiBody($this->api('POST', 'servers/status',
			['players_online' => 1, 'players_max' => 10, 'instance_id' => $instance]));
		return $body['shared_key'];
	}
}
