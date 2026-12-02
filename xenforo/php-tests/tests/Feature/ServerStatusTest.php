<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/**
 * POST api/craftlink/servers/status: stores the latest report per API key. The same checks as
 * dev/e2e/api_status.js, run in-process and rolled back after each test.
 */
class ServerStatusTest extends TestCase
{
	use UsesDatabaseTransactions;

	protected function setUp(): void
	{
		parent::setUp();

		// Api routes need general.view before any add-on check runs.
		$this->actingAsMember([], ['general' => ['view' => true]]);
	}

	public function test_a_report_is_stored_and_a_later_one_replaces_it(): void
	{
		$key = $this->serverKey();

		$this->assertReplyIsApiResult($this->report(['players_online' => 12, 'players_max' => 100]));
		$this->assertDatabaseHas('xf_mcn_craftlink_server',
			['api_key_id' => $key->api_key_id, 'players_online' => 12, 'players_max' => 100]);

		$this->report(['players_online' => 3, 'players_max' => 100]);
		$this->assertDatabaseHas('xf_mcn_craftlink_server', ['api_key_id' => $key->api_key_id, 'players_online' => 3]);
		$this->assertDatabaseCount('xf_mcn_craftlink_server', 1, ['api_key_id' => $key->api_key_id]);
	}

	public function test_a_negative_count_is_refused(): void
	{
		$this->serverKey();

		$this->assertInvalidStatus($this->report(['players_online' => -1, 'players_max' => 100]));
	}

	public function test_a_count_that_is_not_a_number_is_refused(): void
	{
		$this->serverKey();

		$this->assertInvalidStatus($this->report(['players_online' => 'lots', 'players_max' => 100]));
	}

	public function test_a_key_without_the_scope_is_refused(): void
	{
		$this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false, 'scopes' => []]);

		$reply = $this->report(['players_online' => 1, 'players_max' => 1]);

		$this->assertReplyIsError($reply, 403);
		$this->assertDatabaseCount('xf_mcn_craftlink_server', 0);
	}

	/**
	 * A key holding only CraftLink's scope, as a game server's does. The framework doesn't save the
	 * key, so it gets an id no real key has; the endpoint only stores the id.
	 */
	private function serverKey(): \XF\Entity\ApiKey
	{
		$key = $this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false,
			'scopes' => ['craftlink:server']]);
		$key->setTrusted('api_key_id', 999999);
		return $key;
	}

	private function report(array $body)
	{
		return $this->dispatch('craftlink/servers/status', 'api', $body, [], 'POST');
	}

	private function assertInvalidStatus($reply): void
	{
		$this->assertReplyIsError($reply, 400, \XF::phrase('mcn_craftlink_invalid_status')->render('raw'));
	}
}
