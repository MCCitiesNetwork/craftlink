<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Entity\Action;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use PHPUnit\Framework\Attributes\DataProvider;
use Tests\TestCase;
use XF\Entity\User;
use XF\PrintableException;

/** Who may ask for a punishment to be lifted or changed, and what is queued for the game servers. */
class ActionRequestTest extends TestCase
{
	use UsesDatabaseTransactions;

	public function test_staff_cant_unlink_to_act_on_their_own_punishment(): void
	{
		$this->setOptions(['mcnCraftlinkAllowUnlink' => true]);
		$user = $this->staff(['liftPunishments']);
		$this->linkUser($user, self::NOTCH, 'Notch');
		$this->assertTrue($user->canUnlinkCraftLink(), 'nothing active');
		$this->storedPunishment(1);
		$this->assertFalse($user->canUnlinkCraftLink($error));
		$this->assertSame((string) \XF::phrase('mcn_craftlink_unlink_punished_staff'), (string) $error);
		foreach (['changePunishmentReason', 'changePunishmentEnd', 'handleAppeals'] AS $permission)
		{
			$this->setVisitorPermissions($user, ['mcnCraftlink' => [$permission => true]]);
			$this->assertFalse($user->canUnlinkCraftLink(), $permission);
		}
		$this->setVisitorPermissions($user, ['mcnCraftlink' => []]);
		$this->assertTrue($user->canUnlinkCraftLink(), 'an ordinary member still can');
		$this->setOptions(['mcnCraftlinkAllowUnlink' => false]);
		$this->assertFalse($user->canUnlinkCraftLink());
	}

	private const ALL = ['liftPunishments', 'changePunishmentReason', 'changePunishmentEnd'];

	/** Asks, and expects this phrase and an empty queue. */
	private function assertRefused(string $phrase, User $by, Punishment $punishment, string $action, array $changes = []): void
	{
		$queued = (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_job');
		$this->assertSame($phrase, $this->actions()->problem($by, $punishment, $action, $changes));
		try
		{
			$this->actions()->request($by, $punishment, $action, $changes);
			$this->fail("Accepted, though it should be refused with $phrase");
		}
		catch (PrintableException $e)
		{
			$this->assertNotSame('', $e->getMessage());
			$this->assertStringNotContainsString('mcn_craftlink_', $e->getMessage(), 'the phrase exists');
		}
		$this->assertSame($queued, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_job'));
	}

	private function actions(): ActionRepository
	{
		return \XF::repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
	}

	public static function permissions(): array
	{
		return [
			'lift' => ['liftPunishments', 'lift', []],
			'reason' => ['changePunishmentReason', 'change', ['reason' => 'Other']],
			'end' => ['changePunishmentEnd', 'change', ['end_date' => 4102444800]],
		];
	}

	#[DataProvider('permissions')]
	public function test_without_the_permission_nothing_can_be_asked(string $needed, string $action, array $changes): void
	{
		$this->serverCanAct();
		$punishment = $this->storedPunishment(1);

		$others = $this->staff(array_diff(self::ALL, [$needed]));
		$this->assertRefused('mcn_craftlink_action_no_permission', $others, $punishment, $action, $changes);

		$allowed = $this->staff([$needed], 'cl_allowed');
		$this->assertNull($this->actions()->problem($allowed, $punishment, $action, $changes));
	}

	public function test_changing_both_needs_both_permissions(): void
	{
		$this->serverCanAct();
		$by = $this->staff(['changePunishmentReason']);

		$this->assertRefused('mcn_craftlink_action_no_permission', $by, $this->storedPunishment(1), 'change', ['reason' => 'Other', 'end_date' => 4102444800]);
	}

	public function test_nobody_acts_on_their_own_punishment(): void
	{
		$this->serverCanAct();
		$by = $this->staff(self::ALL);
		$this->linkUser($by, self::NOTCH, 'Notch');

		$this->assertRefused('mcn_craftlink_action_own', $by, $this->storedPunishment(1), 'lift');
	}

	public function test_only_one_action_can_be_pending(): void
	{
		$this->serverCanAct();
		$by = $this->staff(self::ALL);
		$punishment = $this->storedPunishment(1);
		$this->actions()->request($by, $punishment, 'lift', []);

		$this->assertNotNull($this->freshPunishment(1)->getPendingAction());
		$this->assertRefused('mcn_craftlink_action_pending', $by, $this->freshPunishment(1), 'change', ['reason' => 'Other']);
		// Another punishment is free, and so is this one once the first is over its time.
		$this->assertNull($this->actions()->problem($by, $this->storedPunishment(2), 'lift', []));
		\XF::db()->update('xf_mcn_craftlink_action', ['expiry_date' => \XF::$time], '1=1');
		$this->assertNull($this->freshPunishment(1)->getPendingAction());
		$this->assertInstanceOf(Action::class, $this->actions()->request($by, $this->freshPunishment(1), 'lift', []));
	}

	public static function servers(): array
	{
		return [
			'none' => [[], 'ban'],
			'silent for 61 seconds' => [[['punishment', 'deportation'], 61], 'ban'],
			'one that takes no actions' => [[[], 0], 'ban'],
			'one that can only do the others, for a deportation' => [[['punishment'], 0], 'deportation'],
		];
	}

	#[DataProvider('servers')]
	public function test_nothing_is_queued_when_no_server_can_do_it(array $server, string $type): void
	{
		if ($server)
		{
			$this->serverCanAct(...$server);
		}

		$this->assertRefused('mcn_craftlink_action_no_server', $this->staff(self::ALL), $this->storedPunishment(1, ['type' => $type]), 'lift');
	}

	public function test_a_kick_an_expired_and_a_lifted_punishment_are_refused(): void
	{
		$this->serverCanAct();
		$by = $this->staff(self::ALL);
		foreach ([['type' => 'kick'], ['started_at' => \XF::$time - 100, 'ends_at' => \XF::$time - 50], ['lifted' => true]] AS $i => $changes)
		{
			$this->assertRefused('mcn_craftlink_action_not_active', $by, $this->storedPunishment($i + 1, $changes), 'lift');
		}
	}

	public static function reasons(): array
	{
		return [
			'blank' => ['ban', '   ', 'mcn_craftlink_action_reason_empty'],
			'257 characters' => ['ban', str_repeat('a', 257), 'mcn_craftlink_action_reason_long'],
			'256 emoji' => ['ban', str_repeat('🔥', 256), null],
			'174 for a deportation' => ['deportation', str_repeat('a', 174), 'mcn_craftlink_action_reason_long'],
			'173 for a deportation' => ['deportation', str_repeat('a', 173), null],
			// Deportation counts an emoji as two
			'87 emoji for a deportation' => ['deportation', str_repeat('🔥', 87), 'mcn_craftlink_action_reason_long'],
			'a line break' => ['ban', "One\nTwo", 'mcn_craftlink_action_reason_text'],
			'a LibertyBans variable' => ['ban', 'Bye %VICTIM%', 'mcn_craftlink_action_reason_text'],
			'a variable with a digit' => ['ban', 'Bye %A1%', 'mcn_craftlink_action_reason_text'],
			'percentages' => ['ban', 'Stole 100% and 50%', null],
			'a mute made to look like a deportation' => ['mute', 'Deportation: x', 'mcn_craftlink_action_reason_text'],
			'the same for a ban' => ['ban', 'Deportation: x', null],
		];
	}

	#[DataProvider('reasons')]
	public function test_bad_reasons_are_refused(string $type, string $reason, ?string $phrase): void
	{
		$this->serverCanAct();
		$by = $this->staff(self::ALL);
		$punishment = $this->storedPunishment(1, ['type' => $type]);

		if ($phrase === null)
		{
			$this->assertNull($this->actions()->problem($by, $punishment, 'change', ['reason' => $reason]));
		}
		else
		{
			$this->assertRefused($phrase, $by, $punishment, 'change', ['reason' => $reason]);
		}
	}

	public function test_an_end_in_the_past_is_refused(): void
	{
		$this->serverCanAct();
		$by = $this->staff(self::ALL);
		$punishment = $this->storedPunishment(1, ['ends_at' => \XF::$time + 500]);

		$this->assertRefused('mcn_craftlink_action_end_past', $by, $punishment, 'change', ['end_date' => \XF::$time]);
		$this->assertNull($this->actions()->problem($by, $punishment, 'change', ['end_date' => 0]), 'permanent');
		$century = \XF::$time + 100 * 365 * 86400;
		$this->assertSame($century, $this->actions()->request($by, $punishment, 'change', ['end_date' => $century])->new_end_date);
	}

	public function test_a_change_that_changes_nothing_is_refused(): void
	{
		$this->serverCanAct();

		$this->assertRefused('mcn_craftlink_action_nothing', $this->staff(self::ALL), $this->storedPunishment(1), 'change',
			['reason' => 'Griefing', 'end_date' => 0]);
	}

	public function test_a_long_reason_left_alone_is_neither_checked_nor_sent(): void
	{
		$this->serverCanAct();
		$long = str_repeat('a', 200);
		$punishment = $this->storedPunishment(1, ['type' => 'deportation', 'reason' => $long]);

		$action = $this->actions()->request($this->staff(['changePunishmentEnd']), $punishment, 'change', ['reason' => $long, 'end_date' => 4102444800]);

		$this->assertNull($action->new_reason);
		$payload = json_decode($this->dbValue('SELECT payload FROM xf_mcn_craftlink_job'), true);
		$this->assertSame(['ends_at' => null], $payload['expected']);
		$this->assertSame(['ends_at' => 4102444800], $payload['changes']);
	}

	public function test_the_payload_matches_the_contract_sample(): void
	{
		[$change, $lift] = self::sample('jobs-claim.actions.response.json')['jobs'];
		$this->serverCanAct();
		$by = $this->staff(self::ALL, 'Forum Staff');
		$this->storedPunishment(41);
		$this->storedPunishment(42, ['type' => 'deportation', 'uuid' => self::JEB, 'name' => 'jeb_']);

		$this->actions()->request($by, $this->freshPunishment(41), 'change', ['reason' => 'Griefing at spawn', 'end_date' => 1801353600]);
		$this->linkUser($by, self::NOTCH, 'Notch');
		$by->clearCache('CraftLink');
		\XF::em()->clearEntityCache('XF:User');
		$linked = \XF::em()->find('XF:User', $by->user_id);
		$this->actions()->request($linked, $this->freshPunishment(42), 'lift', []);

		$jobs = \XF::db()->fetchAll('SELECT * FROM xf_mcn_craftlink_job ORDER BY job_id');
		foreach ([$change, $lift] AS $i => $sample)
		{
			$this->assertSame([$sample['type'], $sample['uuid'], $sample['name'], $sample['payload']],
				[$jobs[$i]['job_type'], $jobs[$i]['minecraft_uuid'], $jobs[$i]['minecraft_name'], json_decode($jobs[$i]['payload'], true)]);
		}
		// Read as an object by the plugin, so an empty one must not be a list.
		$this->assertStringContainsString('"expected":{},"changes":{}', $jobs[1]['payload']);
	}
}
