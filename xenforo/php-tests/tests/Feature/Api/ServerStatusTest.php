<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** POST servers/status: the latest report per API key. */
class ServerStatusTest extends TestCase
{
	use UsesDatabaseTransactions;

	public function test_a_report_is_stored_and_a_later_one_replaces_it(): void
	{
		$key = $this->actingAsServer();

		$this->assertSame(['success' => true],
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
}
