<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** What a game server is told to show on a ban screen. */
class AppealCodesTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const SHAPE = '/^[B-DF-HJKMNP-RTVWXY3479]{4}-[B-DF-HJKMNP-RTVWXY3479]{4}$/';

	protected function setUp(): void
	{
		parent::setUp();
		$this->setOptions(['mcnCraftlinkAppeals' => true]);
		$this->actingAsServer();
	}

	private function ask(string $uuid = self::NOTCH): array
	{
		return $this->apiBody($this->api('POST', 'appeal-codes', ['uuid' => $uuid, 'name' => 'Notch']));
	}

	public function test_a_player_gets_a_code_and_keeps_it(): void
	{
		$first = $this->ask();
		$this->assertMatchesRegularExpression(self::SHAPE, $first['code']);
		$this->assertStringEndsWith('appeals/', $first['url']);
		\XF::db()->update('xf_mcn_craftlink_appeal_code', ['expiry_date' => \XF::$time + 60], '1=1');
		$again = $this->ask();
		$this->assertSame($first['code'], $again['code']);
		$this->assertSame(\XF::$time + 1800, $again['expires_at']);
		\XF::db()->update('xf_mcn_craftlink_appeal_code', ['expiry_date' => \XF::$time - 1], '1=1');
		$this->assertNotSame($first['code'], $this->ask()['code'], 'an expired one is replaced');
		$this->assertSame('1', (string) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_code'));
	}

	public function test_a_linked_player_needs_no_code(): void
	{
		$this->linkUser($this->createUserAccount('cl_linked', ['email' => 'linked@example.com']), self::NOTCH, 'Notch');
		$body = $this->ask();
		$this->assertNull($body['code']);
		$this->assertNull($body['expires_at']);
	}

	public function test_it_is_refused_while_appeals_are_off_or_for_a_bad_uuid(): void
	{
		$this->assertSame(400, $this->api('POST', 'appeal-codes', ['uuid' => 'nope', 'name' => 'Notch'])->getResponseCode());
		$this->setOptions(['mcnCraftlinkAppeals' => false]);
		$this->assertApiError($this->api('POST', 'appeal-codes', ['uuid' => self::NOTCH, 'name' => 'Notch']), 403, 'craftlink_appeals_off');
	}
}
