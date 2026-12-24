<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** GET handshake and POST link-codes. Key rejection on a private or closed forum is in dev/e2e/api_http.spec.js. */
class LinkCodesTest extends TestCase
{
	use UsesDatabaseTransactions;

	public function test_the_handshake_names_the_api_version_and_the_key(): void
	{
		$this->actingAsServer(900001, 'Survival');

		$body = $this->apiBody($this->api('GET', 'handshake'));

		$this->assertSame(1, $body['api_version']);
		$this->assertSame('Survival', $body['server_name']);
		$this->assertSame(\XF::app()->addOnManager()->getById('MinecraftCitiesNetwork/craftlink')->version_string,
			$body['addon_version']);
		$this->assertSame(['batch', 'punishments', 'actions', 'appeals', 'votes'], $body['features']);
	}

	public function test_a_link_code_is_issued_for_ten_minutes_and_remembers_the_key(): void
	{
		$this->actingAsServer(900001);

		$body = $this->apiBody($this->api('POST', 'link-codes', ['uuid' => self::NOTCH, 'name' => 'Notch']));

		$this->assertMatchesRegularExpression('#craftlink/link/[0-9a-f]{32}/$#', $body['url']);
		$this->assertSame(\XF::$time + 600, $body['expires_at']);
		$this->assertDatabaseHas('xf_mcn_craftlink_link_code',
			['minecraft_uuid' => self::NOTCH, 'minecraft_name' => 'Notch', 'api_key_id' => 900001]);
	}

	public function test_a_new_code_replaces_the_old_one_and_any_uuid_form_is_accepted(): void
	{
		$this->actingAsServer();
		$this->api('POST', 'link-codes', ['uuid' => self::NOTCH, 'name' => 'Notch']);
		$first = $this->dbValue('SELECT code FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid = ?', self::NOTCH);

		$this->apiBody($this->api('POST', 'link-codes',
			['uuid' => strtoupper(str_replace('-', '', self::NOTCH)), 'name' => 'Notch']));

		$this->assertDatabaseCount('xf_mcn_craftlink_link_code', 1, ['minecraft_uuid' => self::NOTCH]);
		$this->assertDatabaseMissing('xf_mcn_craftlink_link_code', ['code' => $first]);
	}

	public function test_an_invalid_uuid_is_refused(): void
	{
		$this->actingAsServer();

		$this->assertApiError($this->api('POST', 'link-codes', ['uuid' => 'nope', 'name' => 'Notch']),
			400, 'craftlink_invalid_uuid');
	}

	public function test_an_invalid_name_is_refused(): void
	{
		$this->actingAsServer();

		$this->assertApiError($this->api('POST', 'link-codes', ['uuid' => self::NOTCH, 'name' => 'a name with spaces']),
			400, 'craftlink_invalid_name');
	}

	public function test_a_floodgate_name_takes_one_prefix_character(): void
	{
		$this->actingAsServer();

		$this->apiBody($this->api('POST', 'link-codes', ['uuid' => '00000000-0000-0000-0009-01f64f2a1b3c', 'name' => '.Steve']));
		$this->assertApiError($this->api('POST', 'link-codes', ['uuid' => self::NOTCH, 'name' => '..Steve']),
			400, 'craftlink_invalid_name');
	}

	public function test_an_already_linked_account_is_a_conflict_naming_the_forum_user(): void
	{
		$this->linkUser($this->createUserAccount('pt_owner'), self::NOTCH, 'Notch');
		$this->actingAsServer();

		$this->assertApiError($this->api('POST', 'link-codes', ['uuid' => self::NOTCH, 'name' => 'Notch']),
			409, 'craftlink_already_linked', ['forum_username' => 'pt_owner']);
	}
}
