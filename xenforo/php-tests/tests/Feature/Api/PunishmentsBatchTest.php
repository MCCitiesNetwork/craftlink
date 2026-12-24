<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** POST punishments/batch: what is stored, and what is refused. Who may send what is in PunishmentsLeaseTest. */
class PunishmentsBatchTest extends TestCase
{
	use UsesDatabaseTransactions;

	protected function setUp(): void
	{
		parent::setUp();
		$this->actingAsServer();
		// These tests send as the server syncing punishments.
		$this->api('POST', 'punishments/lease', ['source' => 'libertybans', 'instance_id' => self::INSTANCE, 'labels' => []]);
	}

	private function send(array $punishments, array $extra = [])
	{
		return $this->api('POST', 'punishments/batch',
			$extra + ['source' => 'libertybans', 'instance_id' => self::INSTANCE, 'punishments' => $punishments]);
	}

	private function codes(array $punishments): array
	{
		return array_column($this->apiBody($this->send($punishments))['results'], 'code');
	}

	private function row(int $id): array
	{
		return \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment WHERE source_id = ?', $id);
	}

	public function test_the_contract_sample_is_stored(): void
	{
		$sample = json_decode(file_get_contents(dirname(__DIR__, 5) . '/contract/v1/punishments-batch.request.json'), true);
		$this->assertSame([null, null], $this->codes($sample['punishments']));
		$this->assertSame(['deportation', 'Alt account', 1801353600, 0],
			[$this->row(42)['punishment_type'], $this->row(42)['reason'], (int) $this->row(42)['end_date'], (int) $this->row(42)['is_lifted']]);
		$this->assertSame([1, 1798765200, 'Notch', 'Console', ''],
			[(int) $this->row(43)['is_lifted'], (int) $this->row(43)['lifted_date'], $this->row(43)['lifted_by_name'], $this->row(43)['staff_name'], $this->row(43)['minecraft_name']]);
	}

	public function test_sending_the_same_punishment_twice_keeps_one_row(): void
	{
		$this->codes([self::punishment(1)]);
		$first = $this->row(1);
		$this->codes([self::punishment(1)]);
		$this->assertSame($first, $this->row(1));
		$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
	}

	public function test_a_report_without_names_never_clears_known_ones(): void
	{
		$this->codes([self::punishment(1, ['lifted' => true, 'lifted_at' => 1798765200, 'lifted_by_uuid' => self::JEB, 'lifted_by_name' => 'jeb_'])]);
		$this->codes([self::punishment(1, ['name' => null, 'staff_uuid' => null, 'staff_name' => null, 'lifted' => true])]);
		$row = $this->row(1);
		$this->assertSame(['Notch', self::JEB, 'jeb_', 1798765200, self::JEB, 'jeb_'],
			[$row['minecraft_name'], $row['staff_uuid'], $row['staff_name'], (int) $row['lifted_date'], $row['lifted_by_uuid'], $row['lifted_by_name']]);
	}

	public function test_a_punishment_wrongly_marked_lifted_can_be_opened_again(): void
	{
		$this->codes([self::punishment(1, ['lifted' => true])]);
		$this->codes([self::punishment(1)]);
		$this->assertSame(0, (int) $this->row(1)['is_lifted']);
	}

	public function test_a_lifted_punishment_stays_lifted_after_its_end_has_passed(): void
	{
		$lifted = ['lifted' => true, 'lifted_at' => 1798765200, 'lifted_by_uuid' => self::JEB, 'lifted_by_name' => 'jeb_'];
		$this->codes([self::punishment(1, $lifted + ['ends_at' => \XF::$time - 100])]);
		// LibertyBans can't tell a lifted punishment from one that ran out once its end has passed.
		$this->codes([self::punishment(1, ['ends_at' => \XF::$time - 100])]);
		$row = $this->row(1);
		$this->assertSame([1, 'jeb_'], [(int) $row['is_lifted'], $row['lifted_by_name']]);
	}

	public function test_a_deportation_is_never_turned_back_into_a_mute(): void
	{
		$this->codes([self::punishment(1, ['type' => 'deportation', 'reason' => 'Alt account', 'ends_at' => 1801353600])]);
		$this->codes([self::punishment(1, ['type' => 'mute', 'reason' => 'Deportation: Alt account (Expiry: x)', 'ends_at' => 1801440000, 'lifted' => true])]);
		$row = $this->row(1);
		$this->assertSame(['deportation', 'Alt account', 1801440000, 1],
			[$row['punishment_type'], $row['reason'], (int) $row['end_date'], (int) $row['is_lifted']]);
	}

	public function test_a_mute_becomes_a_deportation(): void
	{
		$this->codes([self::punishment(1, ['type' => 'mute', 'reason' => 'Deportation: Alt account (Expiry: None)'])]);
		$this->codes([self::punishment(1, ['type' => 'deportation', 'reason' => 'Alt account'])]);
		$this->assertSame(['deportation', 'Alt account'], [$this->row(1)['punishment_type'], $this->row(1)['reason']]);
	}

	public function test_a_hundred_year_ban_is_stored(): void
	{
		$this->assertSame([null], $this->codes([self::punishment(1, ['ends_at' => 4954435200])]));
		$this->assertSame(4954435200, (int) $this->row(1)['end_date']);
	}

	public function test_control_characters_are_removed_from_a_reason(): void
	{
		$this->assertSame([null], $this->codes([self::punishment(1, ['reason' => "Grie\x07fing"])]));
		$this->assertSame('Griefing', $this->row(1)['reason']);
	}

	public function test_a_bad_punishment_holds_up_no_one(): void
	{
		$this->assertSame(['craftlink_invalid_punishment', 'craftlink_invalid_uuid', 'craftlink_invalid_punishment', 'craftlink_invalid_punishment', null], $this->codes([
			self::punishment(1, ['type' => 'fine']), self::punishment(2, ['uuid' => 'x']), self::punishment(0),
			self::punishment(4, ['started_at' => 'yesterday']), self::punishment(5),
		]));
	}

	public function test_a_malformed_request_is_refused_whole(): void
	{
		foreach ([[], array_fill(0, 51, self::punishment(1)), ['a' => self::punishment(1)], ['text']] AS $punishments)
		{
			$this->assertApiError($this->send($punishments), 400, 'craftlink_invalid_batch');
		}
		$this->assertApiError($this->send([self::punishment(1)], ['source' => 'other']), 400, 'craftlink_invalid_batch');
		$this->assertApiError($this->send([self::punishment(1)], ['instance_id' => 'x']), 400, 'craftlink_invalid_batch');
		$this->assertSame(0, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
	}
}
