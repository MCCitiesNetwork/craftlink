<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** Which game server syncs punishments, how far history has been read, and the list of open ones. */
class PunishmentsLeaseTest extends TestCase
{
	use UsesDatabaseTransactions;

	/** Another game server's instance ID. */
	private const OTHER = '11111111-2222-4333-8444-555555555555';

	protected function setUp(): void
	{
		parent::setUp();
		$this->actingAsServer(900001);
	}

	private function lease(string $instance = self::INSTANCE, array $labels = []): array
	{
		return $this->apiBody($this->api('POST', 'punishments/lease',
			['source' => 'libertybans', 'instance_id' => $instance, 'labels' => $labels]));
	}

	private function batch(array $body, string $instance = self::INSTANCE)
	{
		return $this->api('POST', 'punishments/batch', $body + ['source' => 'libertybans', 'instance_id' => $instance]);
	}

	public function test_the_first_server_gets_the_lease_and_a_second_waits_until_it_runs_out(): void
	{
		$this->assertSame(['granted' => true, 'lease_seconds' => 90, 'cursor' => null, 'full_read' => true], $this->lease());
		$this->actingAsServer(900002);
		$this->assertFalse($this->lease(self::OTHER)['granted']);
		\XF::db()->update('xf_mcn_craftlink_punishment_sync', ['lease_until' => \XF::$time - 1], '1=1');
		$this->assertTrue($this->lease(self::OTHER)['granted']);
	}

	public function test_a_new_holder_carries_on_from_the_cursor(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['cursor' => ['started_at' => 1798761600, 'id' => 43]]));
		\XF::db()->update('xf_mcn_craftlink_punishment_sync', ['lease_until' => \XF::$time - 1], '1=1');
		$this->actingAsServer(900002);
		$this->assertSame(['started_at' => 1798761600, 'id' => 43], $this->lease(self::OTHER)['cursor']);
	}

	public function test_only_the_holder_may_send_a_cursor_an_end_or_removals(): void
	{
		$this->lease();
		$this->actingAsServer(900002);
		foreach ([['cursor' => ['started_at' => 1, 'id' => 1]], ['history_end' => true], ['removed' => [1]]] AS $part)
		{
			$reply = $this->batch($part + ['punishments' => [self::punishment(7)]], self::OTHER);
			$this->assertApiError($reply, 409, 'craftlink_lease_not_held');
		}
		$this->assertSame(0, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
		$this->assertSame([null], array_column($this->apiBody($this->batch(['punishments' => [self::punishment(7)]], self::OTHER))['results'], 'code'));
	}

	public function test_the_holder_may_send_only_a_cursor_only_an_end_or_only_removals(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1), self::punishment(2)]]));
		foreach ([['cursor' => ['started_at' => 5, 'id' => 9]], ['history_end' => true], ['removed' => [1]]] AS $part)
		{
			$this->assertSame([], $this->apiBody($this->batch($part))['results']);
		}
		$this->assertSame('2', (string) $this->dbValue('SELECT GROUP_CONCAT(source_id) FROM xf_mcn_craftlink_punishment'));
	}

	public function test_a_late_report_from_another_server_never_reopens_or_rewrites_a_punishment(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true, 'reason' => 'New'])]]));
		$this->actingAsServer(900002);
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['reason' => 'Old', 'ends_at' => 1801353600])]], self::OTHER));
		$row = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment');
		$this->assertSame([1, 'New', 0], [(int) $row['is_lifted'], $row['reason'], (int) $row['end_date']]);
	}

	public function test_another_server_can_say_who_lifted_a_punishment(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true])]]));
		$this->actingAsServer(900002);
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true, 'lifted_at' => 1798765200, 'lifted_by_uuid' => self::JEB, 'lifted_by_name' => 'jeb_'])]], self::OTHER));
		$row = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment');
		$this->assertSame([1798765200, 'jeb_'], [(int) $row['lifted_date'], $row['lifted_by_name']]);
	}

	/** Has the holder store a punishment, then another server report it; returns the row after that. */
	private function reportedByAnother(array $first, array ...$then): array
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, $first)]]));
		$this->actingAsServer(900002);
		foreach ($then as $values)
		{
			$this->apiBody($this->batch(['punishments' => [self::punishment(1, $values)]], self::OTHER));
		}
		return \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment');
	}

	public function test_another_server_can_lift_a_punishment(): void
	{
		$row = $this->reportedByAnother([], ['lifted' => true, 'lifted_at' => 1798765200, 'lifted_by_uuid' => self::JEB, 'lifted_by_name' => 'jeb_']);
		$this->assertSame([1, 1798765200, self::JEB, 'jeb_'], [(int) $row['is_lifted'], (int) $row['lifted_date'], $row['lifted_by_uuid'], $row['lifted_by_name']]);
	}

	public function test_another_server_can_turn_a_mute_into_a_deportation(): void
	{
		$row = $this->reportedByAnother(['type' => 'mute', 'reason' => 'Deportation: Alt account (Expiry: None)'],
			['type' => 'deportation', 'reason' => 'Alt account', 'ends_at' => 1801353600]);
		$this->assertSame(['deportation', 'Alt account', 1801353600], [$row['punishment_type'], $row['reason'], (int) $row['end_date']]);
	}

	public function test_another_server_fills_in_missing_names_but_never_changes_one(): void
	{
		$row = $this->reportedByAnother(['name' => null, 'staff_uuid' => self::JEB, 'staff_name' => null],
			['name' => 'Notch', 'staff_uuid' => self::JEB, 'staff_name' => 'jeb_'],
			['name' => 'Old', 'staff_uuid' => self::JEB, 'staff_name' => 'Older']);
		$this->assertSame(['Notch', 'jeb_'], [$row['minecraft_name'], $row['staff_name']]);
	}

	public function test_a_full_read_deletes_what_it_did_not_find(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1), self::punishment(2)]]));
		\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], 'source_id = 1');
		$this->apiBody($this->batch(['history_end' => true]));
		$this->assertSame('2', (string) $this->dbValue('SELECT GROUP_CONCAT(source_id) FROM xf_mcn_craftlink_punishment'));
		$this->assertFalse($this->lease()['full_read']);
	}

	public function test_a_full_read_that_would_delete_most_punishments_deletes_none(): void
	{
		// 20 missing of 39 is over half; 20 missing of 40 is not.
		foreach ([[19, 39, 1], [20, 20, 0]] AS [$found, $left, $held])
		{
			\XF::db()->delete('xf_mcn_craftlink_punishment', '1=1');
			\XF::db()->delete('xf_mcn_craftlink_punishment_sync', '1=1');
			$this->lease();
			$this->apiBody($this->batch(['punishments' => array_map(fn($id) => self::punishment($id), range(1, 20 + $found))]));
			\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], 'source_id <= 20');
			$this->apiBody($this->batch(['history_end' => true]));
			$this->assertSame($left, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
			$this->assertSame($held, (int) $this->dbValue('SELECT removal_held FROM xf_mcn_craftlink_punishment_sync'));
		}
	}

	public function test_a_reset_stops_a_batch_that_was_on_its_way(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1)]]));
		\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], '1=1');
		\XF::repository('MinecraftCitiesNetwork\craftlink:PunishmentSyncRepository')->restartRead('libertybans');
		$this->assertApiError($this->batch(['cursor' => ['started_at' => 5, 'id' => 9], 'history_end' => true]), 409, 'craftlink_lease_not_held');
		$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
		$this->assertSame(['granted' => true, 'lease_seconds' => 90, 'cursor' => null, 'full_read' => true], $this->lease());
	}

	public function test_a_label_seen_for_the_first_time_restarts_the_read_once(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['cursor' => ['started_at' => 5, 'id' => 9], 'history_end' => true]));
		$this->assertSame([null, true], [$this->lease(self::INSTANCE, ['deportation'])['cursor'], $this->lease(self::INSTANCE, ['deportation'])['full_read']]);
		$this->apiBody($this->batch(['cursor' => ['started_at' => 5, 'id' => 9]]));
		$this->assertSame(['started_at' => 5, 'id' => 9], $this->lease(self::INSTANCE, ['deportation'])['cursor']);
	}

	public function test_the_open_list_leaves_out_kicks_and_lifted_and_expired_punishments(): void
	{
		$this->apiBody($this->batch(['punishments' => [
			self::punishment(1), self::punishment(2, ['type' => 'kick']), self::punishment(3, ['lifted' => true]),
			self::punishment(4, ['ends_at' => \XF::$time - 5]), self::punishment(5, ['ends_at' => \XF::$time + 500]),
		]]));
		$body = $this->apiBody($this->api('GET', 'punishments/open', ['source' => 'libertybans', 'after' => 0]));
		$this->assertSame([[1, 5], false], [array_column($body['punishments'], 'id'), $body['more']]);
		$body = $this->apiBody($this->api('GET', 'punishments/open', ['source' => 'libertybans', 'after' => 1]));
		$this->assertSame([5], array_column($body['punishments'], 'id'));
	}

	public function test_a_long_open_list_comes_in_pages(): void
	{
		$this->apiBody($this->batch(['punishments' => [self::punishment(1), self::punishment(2), self::punishment(3)]]));
		$repo = \XF::repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		foreach ([[0, 2, [1, 2], true], [2, 2, [3], false], [0, 3, [1, 2, 3], false]] as [$after, $limit, $ids, $more])
		{
			$page = $repo->open('libertybans', $after, $limit);
			$this->assertSame([$ids, $more], [array_column($page['punishments'], 'id'), $page['more']]);
		}
	}

	public function test_the_cursor_does_not_pass_a_punishment_that_failed_to_store(): void
	{
		$this->lease();
		$bad = self::punishment(1, ['reason' => str_repeat('x', 70000)]);
		$this->apiBody($this->batch(['punishments' => [$bad, self::punishment(2)], 'cursor' => ['started_at' => 5, 'id' => 9]]));
		$this->assertNull($this->lease()['cursor']);
		$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
	}

	public function test_the_holder_does_not_reopen_a_punishment_an_event_lifted(): void
	{
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true, 'lifted_at' => \XF::$time - 5, 'lifted_by_name' => 'Alex'])]]));
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1)]]));
		$this->assertSame(1, (int) $this->dbValue('SELECT is_lifted FROM xf_mcn_craftlink_punishment'));
	}

	public function test_the_holder_can_reopen_a_punishment_lifted_long_ago(): void
	{
		// Such as when the lift failed in game, or LibertyBans' database was restored from a backup.
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true, 'lifted_at' => \XF::$time - 3600, 'lifted_by_name' => 'Alex'])]]));
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1)]]));
		$this->assertSame(0, (int) $this->dbValue('SELECT is_lifted FROM xf_mcn_craftlink_punishment'));
		// A later lift that nobody is named for isn't Alex's.
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true])]]));
		$this->assertSame(['1', '0', ''], array_map('strval', array_values(
			\XF::db()->fetchRow('SELECT is_lifted, lifted_date, lifted_by_name FROM xf_mcn_craftlink_punishment'))));
	}

	public function test_a_later_report_does_not_replace_who_lifted_a_punishment_or_when(): void
	{
		$this->lease();
		$other = '99999999-9999-4999-8999-999999999999';
		$first = ['lifted' => true, 'lifted_at' => 1798761700, 'lifted_by_uuid' => '22222222-2222-4222-8222-222222222222', 'lifted_by_name' => 'Alex'];
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, $first)]]));
		$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted_at' => 1798769999, 'lifted_by_uuid' => $other, 'lifted_by_name' => 'Steve'] + $first)]]));
		$this->assertSame(['1798761700', 'Alex'], array_map('strval', array_values(
			\XF::db()->fetchRow('SELECT lifted_date, lifted_by_name FROM xf_mcn_craftlink_punishment'))));
	}

	public function test_a_full_read_with_a_punishment_that_failed_to_store_is_not_ended(): void
	{
		$this->lease();
		$this->apiBody($this->batch(['punishments' => [self::punishment(1)]]));
		\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], '1=1');
		// Too long for the column, so the database refuses it.
		$body = $this->apiBody($this->batch(['punishments' => [self::punishment(1, ['reason' => str_repeat('x', 70000)])], 'history_end' => true]));
		$this->assertSame('craftlink_report_failed', $body['results'][0]['code']);
		$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
		$this->assertTrue($this->lease()['full_read']);
	}

	public function test_a_malformed_cursor_label_or_page_is_refused(): void
	{
		$this->lease();
		foreach ([['cursor' => 'x'], ['cursor' => ['started_at' => 5]], ['history_end' => 'yes'], ['removed' => ['x']], []] AS $part)
		{
			$this->assertApiError($this->batch($part), 400, 'craftlink_invalid_batch');
		}
		$this->assertApiError($this->api('POST', 'punishments/lease', ['source' => 'libertybans', 'instance_id' => self::INSTANCE, 'labels' => 'x']), 400, 'craftlink_invalid_batch');
		$this->assertApiError($this->api('GET', 'punishments/open', ['source' => 'other', 'after' => 0]), 400, 'craftlink_invalid_batch');
	}
}
