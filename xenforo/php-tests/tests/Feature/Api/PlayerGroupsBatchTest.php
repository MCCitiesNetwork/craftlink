<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** POST players/groups-batch: many players' groups in one request, each player taken or refused on its own. */
class PlayerGroupsBatchTest extends TestCase
{
	use UsesDatabaseTransactions;

	private \XF\Entity\User $notch;

	protected function setUp(): void
	{
		parent::setUp();
		$this->notch = $this->createUserAccount('pt_notch');
		$this->linkUser($this->notch, self::NOTCH, 'Notch');
		$this->actingAsServer();
	}

	private function batch($players)
	{
		return $this->api('POST', 'players/groups-batch', ['players' => $players]);
	}

	private static function player(string $uuid, $groups = ['vip'], array $extra = []): array
	{
		return ['uuid' => $uuid, 'groups' => $groups, 'tracks' => []] + $extra;
	}

	public function test_each_player_gets_a_result_in_order_and_a_bad_one_holds_up_no_one(): void
	{
		$body = $this->apiBody($this->batch([
			self::player('not-a-uuid'),
			self::player(self::JEB),
			self::player(self::NOTCH, ['vip'], ['name' => 'Notch2']),
			self::player(self::NOTCH, ['vip'], ['name' => 'bad name!']),
			self::player(self::NOTCH, 'vip'),
		]));

		$this->assertSame([
			['uuid' => 'not-a-uuid', 'code' => 'craftlink_invalid_uuid'],
			['uuid' => self::JEB, 'code' => 'craftlink_not_linked'],
			['uuid' => self::NOTCH, 'code' => null],
			['uuid' => self::NOTCH, 'code' => 'craftlink_invalid_name'],
			['uuid' => self::NOTCH, 'code' => 'craftlink_invalid_groups'],
		], $body['results']);
		$this->assertSame('Notch2', $this->dbValue('SELECT minecraft_name FROM xf_mcn_craftlink_link WHERE minecraft_uuid = ?', self::NOTCH));
		$this->assertDatabaseHas('xf_mcn_craftlink_reported', ['user_id' => $this->notch->user_id]);
	}

	public function test_a_batch_must_be_a_list_of_1_to_50_players(): void
	{
		foreach ([[], array_fill(0, 51, self::player(self::NOTCH)), 'abc', ['a' => self::player(self::NOTCH)], ['not an object']] AS $players)
		{
			$this->assertApiError($this->batch($players), 400, 'craftlink_invalid_batch');
		}
	}
}
