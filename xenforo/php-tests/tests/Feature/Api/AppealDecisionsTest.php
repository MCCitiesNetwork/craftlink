<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Service\Appeals;
use Tests\TestCase;
use XF\Entity\User;
use XF\Mvc\Reply\AbstractReply;

/** Replying to and deciding appeals through a staff bot. See docs/bot-api.md. */
class AppealDecisionsTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const ALL = ['handleAppeals', 'liftPunishments', 'changePunishmentReason', 'changePunishmentEnd'];
	private const SCOPES = ['craftlink:appeals', 'craftlink:appeals_decide'];
	private const LATER = 4102444800;

	/** One good call to each endpoint. */
	private const CALLS = [
		['reply', ['message' => 'Hello']],
		['deny', ['message' => 'No']],
		['accept', ['action' => 'lift', 'message' => 'Sorry']],
		['accept', ['action' => 'change', 'message' => '', 'reason' => 'Other', 'expected_reason' => 'Griefing']],
	];

	private User $player;

	private User $judge;

	private Appeal $appeal;

	protected function setUp(): void
	{
		parent::setUp();
		$this->setOptions(['mcnCraftlinkAppeals' => true, 'mcnCraftlinkAppealCooldown' => 14]);
		$this->player = $this->createUserAccount('cl_punished', ['email' => 'punished@example.com']);
		$this->linkUser($this->player, self::NOTCH, 'Notch');
		$this->judge = $this->staff(self::ALL, 'cl_judge');
		$this->serverCanAct();
		$this->appeal = $this->appeals()->open($this->player, $this->storedPunishment(1), "It wasn't me");
		$this->actingAsBot($this->judge);
	}

	private function appeals(): Appeals
	{
		return \XF::service('MinecraftCitiesNetwork\craftlink:Appeals');
	}

	private function actingAsBot(User $user, array $permissions = self::ALL, array $scopes = self::SCOPES, bool $super = false): void
	{
		$this->actingAs($user, ['general' => ['view' => true], 'mcnCraftlink' => array_fill_keys($permissions, true)]);
		$this->actingAsApiKey(['is_super_user' => $super, 'allow_all_scopes' => false, 'scopes' => $scopes]);
	}

	private function fresh(): void
	{
		foreach (['Appeal', 'AppealMessage', 'Punishment', 'Action'] AS $entity)
		{
			\XF::em()->clearEntityCache("MinecraftCitiesNetwork\\craftlink:$entity");
		}
	}

	private function call(string $what, array $body = [], ?int $id = null): AbstractReply
	{
		$this->fresh();
		return $this->api('POST', 'appeals/' . ($id ?? $this->appeal->appeal_id) . '/' . $what, $body);
	}

	private function done(string $what, array $body = []): array
	{
		return $this->apiBody($this->call($what, $body))['appeal'];
	}

	private function one(): array
	{
		$this->fresh();
		return $this->apiBody($this->api('GET', "appeals/{$this->appeal->appeal_id}"))['appeal'];
	}

	/** Everything a call could have stored. */
	private function stored(): array
	{
		$db = \XF::db();
		return [
			$db->fetchAll('SELECT * FROM xf_mcn_craftlink_appeal ORDER BY appeal_id'),
			$db->fetchAll('SELECT * FROM xf_mcn_craftlink_appeal_message ORDER BY message_id'),
			$db->fetchAll('SELECT * FROM xf_mcn_craftlink_action ORDER BY action_id'),
			$db->fetchAll('SELECT * FROM xf_mcn_craftlink_job ORDER BY job_id'),
			$db->fetchAll('SELECT * FROM xf_mcn_craftlink_punishment ORDER BY punishment_id'),
			$db->fetchAll("SELECT * FROM xf_flood_check WHERE flood_action = 'mcn_craftlink_appeal'"),
			$db->fetchOne("SELECT COUNT(*) FROM xf_user_alert WHERE content_type LIKE 'mcn_craftlink%'"),
		];
	}

	private function assertRefused(int $status, string $code, string $what, array $body = [], ?int $id = null): void
	{
		$before = $this->stored();
		$this->assertApiError($this->call($what, $body, $id), $status, $code);
		$this->assertSame($before, $this->stored(), "$what stored something");
	}

	private function assertAllRefused(int $status, string $code, ?int $id = null): void
	{
		foreach (self::CALLS AS [$what, $body])
		{
			$this->assertRefused($status, $code, $what, $body, $id);
		}
	}

	private function lastMessage(): array
	{
		return \XF::db()->fetchRow('SELECT user_id, is_staff, message FROM xf_mcn_craftlink_appeal_message ORDER BY message_id DESC LIMIT 1');
	}

	public function test_a_reply_is_the_staff_members_own(): void
	{
		$appeal = $this->done('reply', ['message' => " Tell me <b>more</b>\r\nplease "]);
		$this->assertSame(['player', 2, 'open'], [$appeal['waiting_for'], $appeal['message_count'], $appeal['state']]);
		$this->assertEquals(['user_id' => $this->judge->user_id, 'is_staff' => 1, 'message' => "Tell me <b>more</b>\nplease"], $this->lastMessage());
		$this->assertSame('1', (string) $this->dbValue("SELECT COUNT(*) FROM xf_user_alert WHERE alerted_user_id = ? AND action = 'reply'", $this->player->user_id));
	}

	public function test_a_second_reply_has_to_wait(): void
	{
		$this->assertRefused(400, 'craftlink_invalid_message', 'reply', ['message' => '  ']);
		$this->done('reply', ['message' => 'One']);
		$this->assertRefused(429, 'craftlink_too_soon', 'reply', ['message' => 'Two']);
		$this->assertApiError($this->call('reply', ['message' => 'Two']), 429, 'craftlink_too_soon', ['seconds' => 30]);
		$this->assertSame('denied', $this->done('deny', ['message' => ''])['state'], 'a decision never waits');
	}

	public function test_denying(): void
	{
		$appeal = $this->done('deny', ['message' => 'The logs show it']);
		$this->assertSame(['denied', null, null, 2], [$appeal['state'], $appeal['outcome'], $appeal['pending_action'], $appeal['message_count']]);
		$this->assertSame($this->judge->user_id, (int) $this->dbValue('SELECT decide_user_id FROM xf_mcn_craftlink_appeal'));
		$this->assertAllRefused(409, 'craftlink_appeal_closed');
	}

	public function test_denying_without_a_message(): void
	{
		$this->assertSame(['denied', 1], array_values(array_intersect_key($this->done('deny', ['message' => '']), ['state' => 1, 'message_count' => 1])));
	}

	public function test_accepting_asks_a_game_server_first(): void
	{
		$appeal = $this->done('accept', ['action' => 'lift', 'message' => 'Sorry', 'reason' => 'ignored']);
		$this->assertSame(['open', 'lift'], [$appeal['state'], $appeal['pending_action']]);
		$this->assertTrue($appeal['actions']['lift'], 'what the member may do is told apart from what is waiting');
		$this->assertSame('lift', $this->one()['pending_action']);
		$action = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_action');
		$this->assertSame(['lift', $this->judge->user_id, $this->appeal->appeal_id, null],
			[$action['action'], (int) $action['user_id'], (int) $action['appeal_id'], $action['new_reason']]);
		$this->assertRefused(409, 'craftlink_action_pending', 'deny', ['message' => '']);
		$this->assertRefused(409, 'craftlink_action_pending', 'accept', ['action' => 'lift', 'message' => '']);
	}

	public function test_accepting_with_a_change(): void
	{
		$appeal = $this->done('accept', ['action' => 'change', 'message' => '', 'reason' => 'Swearing', 'expected_reason' => 'Griefing',
			'ends_at' => self::LATER, 'expected_ends_at' => 0]);
		$this->assertSame(['change', 1], [$appeal['pending_action'], $appeal['message_count']]);
		$this->assertEquals(['new_reason' => 'Swearing', 'new_end_date' => self::LATER], \XF::db()->fetchRow('SELECT new_reason, new_end_date FROM xf_mcn_craftlink_action'));
	}

	public function test_only_what_differs_is_changed(): void
	{
		\XF::db()->update('xf_mcn_craftlink_punishment', ['reason' => ' Griefing  ', 'end_date' => self::LATER + 7], '1=1');
		$same = ['action' => 'change', 'message' => '', 'reason' => ' Griefing  ', 'expected_reason' => ' Griefing  ', 'expected_ends_at' => self::LATER + 7];
		$this->assertRefused(400, 'craftlink_action_nothing', 'accept', $same + ['ends_at' => self::LATER]);
		$this->done('accept', $same + ['ends_at' => 0]);
		$this->assertEquals(['new_reason' => null, 'new_end_date' => 0], \XF::db()->fetchRow('SELECT new_reason, new_end_date FROM xf_mcn_craftlink_action'));
	}

	public function test_a_bad_decision_says_what_is_wrong(): void
	{
		$reason = ['action' => 'change', 'expected_reason' => 'Griefing'];
		$end = ['action' => 'change', 'expected_ends_at' => 0];
		foreach ([
			['craftlink_invalid_action', []],
			['craftlink_invalid_action', ['action' => 'Lift']],
			['craftlink_invalid_action', ['action' => ['lift']]],
			['craftlink_action_nothing', ['action' => 'change']],
			['craftlink_action_nothing', $reason + ['reason' => 'Griefing']],
			['craftlink_invalid_change', ['action' => 'change', 'reason' => 'Other']],
			['craftlink_invalid_change', $reason + ['reason' => ['Other']]],
			['craftlink_invalid_change', ['action' => 'change', 'ends_at' => self::LATER]],
			['craftlink_invalid_change', $end + ['ends_at' => null]],
			['craftlink_invalid_change', $end + ['ends_at' => -1]],
			['craftlink_invalid_change', $end + ['ends_at' => 'tomorrow']],
			['craftlink_invalid_change', $end + ['ends_at' => false]],
			['craftlink_action_end_past', $end + ['ends_at' => \XF::$time - 100]],
			['craftlink_action_reason_empty', $reason + ['reason' => ' ']],
			['craftlink_action_reason_long', $reason + ['reason' => str_repeat('a', 257)]],
			['craftlink_action_reason_text', $reason + ['reason' => 'By %OPERATOR%']],
			['craftlink_invalid_message', ['action' => 'lift', 'message' => str_repeat('a', 2001)]],
			['craftlink_invalid_message', ['action' => 'lift', 'message' => ['Sorry']]],
		] AS [$code, $body])
		{
			$this->assertRefused(400, $code, 'accept', $body + ['message' => '']);
		}
		$this->assertRefused(400, 'craftlink_invalid_message', 'accept', ['action' => 'lift']);
		foreach ([[], ['message' => null], ['message' => ['No']], ['message' => "No\xff"], ['message' => str_repeat('a', 2001)]] AS $body)
		{
			$this->assertRefused(400, 'craftlink_invalid_message', 'deny', $body);
			$this->assertRefused(400, 'craftlink_invalid_message', 'reply', $body);
		}
	}

	public function test_someone_elses_change_is_not_undone(): void
	{
		\XF::db()->update('xf_mcn_craftlink_punishment', ['reason' => 'New', 'end_date' => self::LATER], '1=1');
		$this->assertRefused(409, 'craftlink_changed_since', 'accept', ['action' => 'change', 'message' => '', 'reason' => 'Other', 'expected_reason' => 'Griefing']);
		$this->assertRefused(409, 'craftlink_changed_since', 'accept', ['action' => 'change', 'message' => '', 'ends_at' => 0, 'expected_ends_at' => 0]);
	}

	public function test_without_a_game_server_nothing_is_accepted(): void
	{
		\XF::db()->delete('xf_mcn_craftlink_server', '1=1');
		$this->assertRefused(409, 'craftlink_action_no_server', 'accept', ['action' => 'lift', 'message' => 'Sorry']);
	}

	public function test_a_punishment_that_is_over(): void
	{
		\XF::db()->update('xf_mcn_craftlink_punishment', ['is_lifted' => 1], '1=1');
		$this->assertAllRefused(409, 'craftlink_appeal_closed');
		\XF::db()->delete('xf_mcn_craftlink_punishment', '1=1');
		$this->assertAllRefused(409, 'craftlink_appeal_closed');
	}

	public function test_a_key_needs_both_scopes(): void
	{
		foreach ([['craftlink:appeals'], ['craftlink:appeals_decide'], ['craftlink:server']] AS $scopes)
		{
			$this->actingAsBot($this->judge, self::ALL, $scopes);
			$this->assertAllRefused(403, 'missing_scope');
		}
		$this->actingAsBot($this->judge, self::ALL, ['craftlink:appeals']);
		$this->assertNull($this->one()['actions']);
	}

	/** With and without a key that may bypass permissions, which must make no difference. */
	public function test_only_staff_who_handle_the_appeal_can_decide_it(): void
	{
		$nobody = $this->createUserAccount('cl_nobody', ['email' => 'nobody@example.com']);
		foreach ([false, true] AS $bypass)
		{
			try
			{
				foreach ([[$nobody, []], [$nobody, array_diff(self::ALL, ['handleAppeals'])], [$this->player, self::ALL]] AS [$user, $permissions])
				{
					$this->actingAsBot($user, $permissions, self::SCOPES, $bypass);
					foreach (self::CALLS AS [$what, $body])
					{
						\XF::setApiBypassPermissions($bypass);
						$this->assertRefused(403, 'craftlink_no_permission', $what, $body);
					}
				}
			}
			finally
			{
				\XF::setApiBypassPermissions(false);
			}
		}
	}

	public function test_nobody_decides_about_their_own_minecraft_account(): void
	{
		\XF::db()->delete('xf_mcn_craftlink_link', 'user_id = ?', $this->player->user_id);
		$this->linkUser($this->judge, self::NOTCH, 'Notch');
		$this->judge->clearCache('CraftLink');
		$this->assertAllRefused(403, 'craftlink_no_permission');
	}

	public function test_accepting_needs_the_permission_for_what_it_does(): void
	{
		$end = ['action' => 'change', 'message' => '', 'ends_at' => self::LATER, 'expected_ends_at' => 0];
		$reason = ['action' => 'change', 'message' => '', 'reason' => 'Other', 'expected_reason' => 'Griefing'];
		$cases = ['liftPunishments' => ['lift', ['action' => 'lift', 'message' => '']], 'changePunishmentReason' => ['change_reason', $reason], 'changePunishmentEnd' => ['change_end', $end]];
		foreach ($cases AS $has => [$allowed])
		{
			foreach ([false, true] AS $bypass)
			{
				$this->actingAsBot($this->judge, ['handleAppeals', $has], self::SCOPES, $bypass);
				$actions = $this->one()['actions'];
				$this->assertSame(['reply', 'deny', $allowed], array_keys(array_filter($actions)));
				foreach ($cases AS $needs => [, $body])
				{
					if ($needs !== $has)
					{
						\XF::setApiBypassPermissions($bypass);
						$this->assertRefused(403, 'craftlink_no_permission', 'accept', $body);
						\XF::setApiBypassPermissions(false);
					}
				}
			}
		}
		$this->assertRefused(403, 'craftlink_no_permission', 'accept', $end + $reason);
	}

	public function test_a_guest_and_a_banned_staff_member_can_do_nothing(): void
	{
		$this->judge->setTrusted('is_banned', true);
		$this->actingAsBot($this->judge, self::ALL, self::SCOPES, true);
		foreach (self::CALLS AS [$what, $body])
		{
			\XF::setApiBypassPermissions(true);
			$before = $this->stored();
			$reply = $this->call($what, $body);
			\XF::setApiBypassPermissions(false);
			$this->assertSame(403, $reply->getResponseCode());
			$this->assertSame($before, $this->stored());
		}
		$this->actingAsGuest(['general' => ['view' => true]]);
		$this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false, 'scopes' => self::SCOPES]);
		$this->assertAllRefused(403, 'craftlink_no_permission');
	}

	/** A locked account may be in the wrong hands. */
	public function test_a_locked_account_can_neither_decide_nor_vote(): void
	{
		$this->judge->setTrusted('security_lock', 'change');
		foreach ([false, true] AS $bypass)
		{
			$this->actingAsBot($this->judge, self::ALL, self::SCOPES, $bypass);
			foreach ([...self::CALLS, ['vote', ['vote' => 'for']]] AS [$what, $body])
			{
				\XF::setApiBypassPermissions($bypass);
				$this->assertRefused(403, 'your_account_is_currently_security_locked', $what, $body);
				\XF::setApiBypassPermissions(false);
			}
		}
		$this->assertSame('0', (string) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_vote'));
	}

	public function test_required_two_step_verification_must_be_on(): void
	{
		$this->setVisitorPermissions($this->judge, ['general' => ['view' => true, 'requireTfa' => true], 'mcnCraftlink' => array_fill_keys(self::ALL, true)]);
		$this->judge->Option->setTrusted('use_tfa', false);
		$this->assertAllRefused(403, 'craftlink_two_step_needed');
		$this->judge->Option->setTrusted('use_tfa', true);
		$this->done('deny', ['message' => '']);
	}

	/** The copy in memory is still open when someone else has just decided it. */
	public function test_a_reply_that_comes_too_late_does_not_start_the_wait(): void
	{
		$this->fresh();
		\XF::em()->find('MinecraftCitiesNetwork\craftlink:Appeal', $this->appeal->appeal_id)->Punishment;
		\XF::db()->update('xf_mcn_craftlink_appeal', ['state' => 'denied'], '1=1');
		$before = $this->stored();
		$this->assertApiError($this->api('POST', "appeals/{$this->appeal->appeal_id}/reply", ['message' => 'Hello']), 409, 'craftlink_appeal_closed');
		$this->assertSame($before, $this->stored());
	}

	public function test_an_appeal_that_is_not_there(): void
	{
		$this->assertAllRefused(404, 'craftlink_appeal_not_found', 999999999);
	}

	public function test_what_can_be_done_is_told_with_the_appeal(): void
	{
		$all = ['reply' => true, 'deny' => true, 'lift' => true, 'change_reason' => true, 'change_end' => true];
		$this->assertSame([$all, null], [$this->one()['actions'], $this->one()['pending_action']]);
		$this->done('deny', ['message' => '']);
		$this->assertSame(array_fill_keys(array_keys($all), false), $this->one()['actions']);
	}
}
