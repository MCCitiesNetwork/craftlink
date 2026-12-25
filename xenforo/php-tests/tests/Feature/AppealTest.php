<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Entity\Action;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Service\Appeals;
use Tests\TestCase;
use XF\Entity\User;
use XF\PrintableException;

/** Who may appeal a punishment and when, who can read an appeal, and what staff can do with it. */
class AppealTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const DAY = 86400;

	protected function setUp(): void
	{
		parent::setUp();
		$this->setOptions(['mcnCraftlinkAppeals' => true, 'mcnCraftlinkAppealCooldown' => 14]);
	}

	/** A member linked to the punished Minecraft account, with these forum permissions. */
	private function player(string $name = 'cl_punished', string $uuid = self::NOTCH, array $permissions = []): User
	{
		$user = $this->createUserAccount($name, ['email' => md5($name) . '@example.com']);
		$this->setVisitorPermissions($user, $permissions);
		$this->linkUser($user, $uuid, 'Notch');
		return $user;
	}

	private function appeals(): Appeals
	{
		return \XF::service('MinecraftCitiesNetwork\craftlink:Appeals');
	}

	private function nextDate(int $sourceId = 1): int
	{
		return \XF::repository('MinecraftCitiesNetwork\craftlink:AppealRepository')->nextDate('libertybans', $sourceId);
	}

	/** The appeal as the database has it now. */
	private function fresh(Appeal $appeal): Appeal
	{
		foreach (['Appeal', 'Punishment', 'Action'] as $type)
		{
			\XF::em()->clearEntityCache("MinecraftCitiesNetwork\\craftlink:$type");
		}
		return \XF::em()->find('MinecraftCitiesNetwork\craftlink:Appeal', $appeal->appeal_id);
	}

	/** Marks it decided this many seconds ago. */
	private function decided(Appeal $appeal, int $secondsAgo, string $state = 'denied'): void
	{
		\XF::db()->update('xf_mcn_craftlink_appeal', ['state' => $state, 'decide_date' => \XF::$time - $secondsAgo], 'appeal_id = ?', $appeal->appeal_id);
	}

	private function assertRefused(string $phrase, callable $try): void
	{
		try
		{
			$try();
		}
		catch (PrintableException $e)
		{
			$this->assertStringContainsString((string) \XF::phrase($phrase, ['date' => 'DATE']), preg_replace('/from .*$/', 'from DATE.', $e->getMessage()));
			return;
		}
		$this->fail("Accepted, though it should be refused with $phrase");
	}

	private function canView(User $user, Appeal $appeal): bool
	{
		return \XF::asVisitor($user, fn() => $appeal->canView());
	}

	public function test_a_member_waiting_for_email_confirmation_can_appeal_and_reply(): void
	{
		$punishment = $this->storedPunishment(1);
		$user = $this->player();
		$user->setTrusted('user_state', 'email_confirm');
		$this->actingAs($user);

		$this->assertReplyTemplate($this->dispatch('appeals/create', 'public', ['punishment_id' => $punishment->punishment_id]), 'mcn_craftlink_appeal_create');
		$this->assertReplyIsRedirect($this->dispatch('appeals/create', 'public', ['punishment_id' => $punishment->punishment_id, 'message' => "It wasn't me"], [], 'POST'));

		$appeal = \XF::em()->findOne('MinecraftCitiesNetwork\craftlink:Appeal', ['user_id' => $user->user_id]);
		$this->assertNotNull($appeal);
		$this->assertSame(['open', true, 'libertybans', 1, 'Griefing'], [$appeal->state, $appeal->awaiting_staff, $appeal->source, $appeal->source_id, $appeal->reason]);

		$this->appeals()->reply($appeal, $user, 'Please look again');
		$this->assertSame(["It wasn't me", 'Please look again'], \XF::db()->fetchAllColumn('SELECT message FROM xf_mcn_craftlink_appeal_message ORDER BY message_id'));
		$this->assertReplyTemplate($this->dispatch("appeals/{$appeal->appeal_id}/"), 'mcn_craftlink_appeal_view');
	}

	public function test_it_works_on_a_forum_guests_cannot_view(): void
	{
		$this->actingAsGuest(['general' => ['view' => false]]);
		$this->assertReplyTemplate($this->dispatch('appeals/'), 'mcn_craftlink_appeals');
		$this->assertReplyIsLoginRequired($this->dispatch('appeals/create'));
	}

	public function test_messages_wait_for_each_other(): void
	{
		$punishment = $this->storedPunishment(1);
		$this->actingAs($this->player());
		$send = fn(string $route, string $message) => $this->dispatch($route, 'public', ['punishment_id' => $punishment->punishment_id, 'message' => $message], [], 'POST');

		// An empty message is refused without starting the wait.
		$this->expectPrintable(fn() => $send('appeals/create', '  '));
		$this->assertReplyIsRedirect($send('appeals/create', 'Hello'));
		$id = $this->dbValue('SELECT appeal_id FROM xf_mcn_craftlink_appeal');
		$this->assertReplyIsError($send("appeals/$id/reply", 'Hello again'));
		$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_message'));
	}

	private function expectPrintable(callable $try): void
	{
		try
		{
			$this->assertReplyIsError($try());
		}
		catch (PrintableException $e)
		{
			$this->addToAssertionCount(1);
		}
	}

	public function test_a_message_has_a_length(): void
	{
		$punishment = $this->storedPunishment(1);
		$user = $this->player();
		$this->assertRefused('please_enter_valid_message', fn() => $this->appeals()->open($user, $punishment, "\r\n "));
		try
		{
			$this->appeals()->open($user, $punishment, str_repeat('ü', 2001));
			$this->fail('2,001 characters were accepted');
		}
		catch (PrintableException $e)
		{
			$this->assertStringContainsString('2000', $e->getMessage());
		}
		$this->appeals()->open($user, $punishment, str_repeat("ü\r\n", 999) . 'üü');
		$this->assertSame(2000, (int) $this->dbValue('SELECT CHAR_LENGTH(message) FROM xf_mcn_craftlink_appeal_message'));
	}

	public function test_a_second_appeal_waits_for_the_cooldown(): void
	{
		$punishment = $this->storedPunishment(1);
		$user = $this->player();
		$first = $this->appeals()->open($user, $punishment, 'One');

		$this->decided($first, 13 * self::DAY);
		$this->assertRefused('mcn_craftlink_appeal_again_from', fn() => $this->appeals()->open($user, $punishment, 'Two'));
		$this->assertSame(\XF::$time + self::DAY, $this->nextDate());

		$this->decided($first, 14 * self::DAY);
		$this->assertSame(0, $this->nextDate());
		$second = $this->appeals()->open($user, $punishment, 'Two');

		$this->decided($second, 0);
		$this->setOption('mcnCraftlinkAppealCooldown', 0);
		$this->appeals()->open($user, $punishment, 'Three');
		$this->assertSame(3, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal'));
	}

	public function test_the_cooldown_follows_the_punishment_to_another_forum_account(): void
	{
		$punishment = $this->storedPunishment(1);
		$this->storedPunishment(2);
		$old = $this->player();
		$this->decided($this->appeals()->open($old, $punishment, 'One'), self::DAY);
		\XF::db()->delete('xf_mcn_craftlink_link', '1=1');
		$new = $this->player('cl_second');

		$this->assertRefused('mcn_craftlink_appeal_again_from', fn() => $this->appeals()->open($new, $punishment, 'Two'));
		$this->assertSame('open', $this->appeals()->open($new, $this->freshPunishment(2), 'Another ban')->state);
	}

	public function test_an_adjusted_punishment_can_be_appealed_again_after_the_cooldown(): void
	{
		$punishment = $this->storedPunishment(1);
		$user = $this->player();
		$first = $this->appeals()->open($user, $punishment, 'One');
		$this->decided($first, 2 * self::DAY, 'accepted');
		$this->assertRefused('mcn_craftlink_appeal_again_from', fn() => $this->appeals()->open($user, $punishment, 'Two'));
		$this->decided($first, 14 * self::DAY, 'accepted');
		$this->assertSame('open', $this->appeals()->open($user, $punishment, 'Two')->state);
	}

	public function test_only_one_can_be_open(): void
	{
		$punishment = $this->storedPunishment(1);
		$user = $this->player();
		$this->appeals()->open($user, $punishment, 'One');
		$this->assertRefused('mcn_craftlink_appeal_already_open', fn() => $this->appeals()->open($user, $punishment, 'Two'));
	}

	public function test_only_an_active_punishment_of_ones_own_can_be_appealed(): void
	{
		$user = $this->player();
		$stranger = $this->player('cl_stranger', self::JEB);
		$unlinked = $this->createUserAccount('cl_unlinked', ['email' => 'cl_unlinked@example.com']);
		$active = $this->storedPunishment(1);

		foreach ([$stranger, $unlinked, \XF::repository('XF:User')->getGuestUser()] as $other)
		{
			$this->assertRefused('mcn_craftlink_appeal_not_yours', fn() => $this->appeals()->open($other, $active, 'Hello'));
		}
		foreach ([['type' => 'kick'], ['lifted' => true], ['ends_at' => \XF::$time - 1, 'started_at' => \XF::$time - 100]] as $i => $changes)
		{
			$this->assertRefused('mcn_craftlink_action_not_active', fn() => $this->appeals()->open($user, $this->storedPunishment(10 + $i, $changes), 'Hello'));
		}
		foreach (['mute', 'warn', 'deportation'] as $i => $type)
		{
			$this->assertSame('open', $this->appeals()->open($user, $this->storedPunishment(20 + $i, ['type' => $type]), 'Hello')->state);
		}
	}

	public function test_a_deleted_members_appeal_is_closed_to_guests(): void
	{
		$appeal = $this->appeals()->open($this->player(), $this->storedPunishment(1), 'Hello');
		\XF::db()->update('xf_mcn_craftlink_appeal', ['user_id' => 0], '1=1');
		$appeal = $this->fresh($appeal);
		$this->assertSame(0, $appeal->user_id);
		$this->assertFalse($this->canView(\XF::repository('XF:User')->getGuestUser(), $appeal));
		$this->assertTrue($this->canView($this->staff(['handleAppeals']), $appeal));
	}

	public function test_the_new_owner_of_the_minecraft_account_cannot_read_it(): void
	{
		$old = $this->player();
		$appeal = $this->appeals()->open($old, $this->storedPunishment(1), 'Hello');
		\XF::db()->delete('xf_mcn_craftlink_link', '1=1');
		$new = $this->player('cl_second');

		$this->assertTrue($this->canView($old, $appeal));
		$this->assertFalse($this->canView($new, $appeal));
		$this->actingAs($new);
		$this->assertReplyIsError($this->dispatch("appeals/{$appeal->appeal_id}/"), 404);
	}

	public function test_staff_names_need_their_permission(): void
	{
		$user = $this->player();
		$appeal = $this->appeals()->open($user, $this->storedPunishment(1), 'Hello');
		$staff = $this->staff(['handleAppeals'], 'cl_judge');
		$message = $this->appeals()->reply($appeal, $staff, 'We will look');

		$this->assertTrue($message->is_staff);
		$name = fn(User $viewer) => (string) \XF::asVisitor($viewer, fn() => $appeal->getAuthorName($message));
		$this->assertSame('Staff', $name($user));
		$this->assertSame('cl_judge', $name($staff));
		$this->assertSame('Staff', $name($this->staff(['handleAppeals'], 'cl_second_judge')));
		$this->assertSame('cl_judge', $name($this->staff(['handleAppeals', 'viewPunishmentStaff'], 'cl_senior')));
	}

	public function test_each_side_is_told_of_an_answer(): void
	{
		$user = $this->player();
		$appeal = $this->appeals()->open($user, $this->storedPunishment(1), 'Hello');
		$told = fn() => \XF::db()->fetchAll("SELECT alerted_user_id, user_id, username, action FROM xf_user_alert WHERE content_type = 'mcn_craftlink_appeal' ORDER BY alert_id");
		$this->assertSame([], $told(), 'a new appeal alerts nobody');

		$staff = $this->staff(['handleAppeals'], 'cl_judge');
		$this->appeals()->reply($appeal, $staff, 'Why?');
		$this->assertFalse($this->fresh($appeal)->awaiting_staff);
		$this->appeals()->reply($appeal, $user, 'Because');
		$this->assertTrue($this->fresh($appeal)->awaiting_staff);
		$this->assertEquals([
			['alerted_user_id' => $user->user_id, 'user_id' => 0, 'username' => '', 'action' => 'reply'],
			['alerted_user_id' => $staff->user_id, 'user_id' => $user->user_id, 'username' => 'cl_punished', 'action' => 'answer'],
		], $told());
	}

	public function test_merging_members_moves_their_appeals(): void
	{
		$old = $this->player();
		$new = $this->createUserAccount('cl_merged', ['email' => 'cl_merged@example.com']);
		$this->appeals()->open($old, $this->storedPunishment(1), 'Hello');

		$service = \XF::service('XF:User\ContentChange', $old);
		$service->setupForMerge($new);
		$this->assertTrue($service->apply()->isCompleted());

		foreach (['appeal', 'appeal_message'] as $table)
		{
			$this->assertEquals(['user_id' => $new->user_id, 'username' => 'cl_merged'], \XF::db()->fetchRow("SELECT user_id, username FROM xf_mcn_craftlink_$table"));
		}
	}

	public function test_merging_two_who_voted_leaves_one_vote(): void
	{
		$appeal = $this->appeals()->open($this->player(), $this->storedPunishment(1), 'Hello');
		$old = $this->staff(['handleAppeals'], 'cl_judge');
		$new = $this->staff(['handleAppeals'], 'cl_second_judge');
		$other = $this->staff(['handleAppeals'], 'cl_third_judge');
		foreach ([[$old, true], [$new, false], [$other, true]] AS [$who, $for])
		{
			$this->appeals()->vote($appeal, $who, $for);
		}
		$service = \XF::service('XF:User\ContentChange', $old);
		$service->setupForMerge($new);
		$this->assertTrue($service->apply()->isCompleted());
		$this->assertSame(['cl_second_judge against', 'cl_third_judge for'], $this->votes());
	}

	public function test_deleting_a_member_keeps_the_appeal_under_the_old_name(): void
	{
		$old = $this->player();
		$this->appeals()->open($old, $this->storedPunishment(1), 'Hello');
		$service = \XF::service('XF:User\ContentChange', $old);
		$service->setupForDelete();
		$this->assertTrue($service->apply()->isCompleted());
		$this->assertEquals(['user_id' => 0, 'username' => 'cl_punished'], \XF::db()->fetchRow('SELECT user_id, username FROM xf_mcn_craftlink_appeal'));
	}

	/** Everyone's vote, as 'name for' or 'name against'. */
	private function votes(): array
	{
		return \XF::db()->fetchAllColumn("SELECT CONCAT(username, IF(is_for, ' for', ' against')) FROM xf_mcn_craftlink_appeal_vote ORDER BY username");
	}

	public function test_each_staff_member_has_one_vote_and_can_change_it(): void
	{
		$appeal = $this->appeals()->open($this->player(), $this->storedPunishment(1), 'Hello');
		$first = $this->staff(['handleAppeals'], 'cl_judge');
		$second = $this->staff(['handleAppeals'], 'cl_second_judge');
		$repo = \XF::repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
		$this->assertSame([], $repo->countVotes([$appeal->appeal_id]));

		$this->appeals()->vote($appeal, $first, true);
		$this->appeals()->vote($appeal, $first, true);
		$this->appeals()->vote($appeal, $second, true);
		$this->assertSame(['cl_judge for', 'cl_second_judge for'], $this->votes());
		$this->appeals()->vote($appeal, $second, false);
		$this->assertSame([$appeal->appeal_id => ['for' => 1, 'against' => 1]], $repo->countVotes([$appeal->appeal_id]));
		$this->appeals()->vote($appeal, $first, null);
		$this->assertSame(['cl_second_judge against'], $this->votes());
	}

	public function test_votes_decide_nothing_and_close_with_the_appeal(): void
	{
		$appeal = $this->appeals()->open($this->player(), $this->storedPunishment(1), 'Hello');
		$staff = $this->staff(['handleAppeals'], 'cl_judge');
		$alerts = $this->dbValue('SELECT COUNT(*) FROM xf_user_alert');
		$this->appeals()->vote($appeal, $staff, true);
		$this->assertSame('open', $this->fresh($appeal)->state);
		$this->assertSame($alerts, $this->dbValue('SELECT COUNT(*) FROM xf_user_alert'), 'nobody is told');

		$this->appeals()->deny($appeal, $staff, '');
		$this->assertSame('denied', $this->fresh($appeal)->state, 'whatever the votes say');
		$this->assertRefused('mcn_craftlink_appeal_closed', fn() => $this->appeals()->vote($this->fresh($appeal), $staff, false));
		$this->assertSame(['cl_judge for'], $this->votes(), 'they stay to be read');
	}

	public function test_only_those_who_handle_an_appeal_can_vote_or_see_the_votes(): void
	{
		$player = $this->player();
		$appeal = $this->appeals()->open($player, $this->storedPunishment(1), 'Hello');
		$judge = $this->staff(['handleAppeals'], 'cl_judge');
		$this->appeals()->vote($appeal, $judge, true);
		$url = "appeals/{$appeal->appeal_id}/";

		$this->actingAs($judge, ['mcnCraftlink' => ['handleAppeals' => true]]);
		$this->assertCount(1, $this->dispatch($url)->getParam('votes')['for']);
		$this->assertSame('for', $this->dispatch($url)->getParam('ownVote'));

		// The player, even one who is staff
		foreach ([[], ['handleAppeals' => true, 'viewPunishmentStaff' => true]] as $permissions)
		{
			$this->actingAs($player, ['mcnCraftlink' => $permissions]);
			$this->assertNull($this->dispatch($url)->getParam('votes'));
			$this->assertReplyIsError($this->dispatch($url . 'vote', 'public', ['vote' => 'for'], [], 'POST'));
		}
		// Someone else without the permission
		$other = $this->createUserAccount('cl_nobody', ['email' => 'nobody@example.com']);
		$this->actingAs($other, ['mcnCraftlink' => []]);
		$this->assertReplyIsError($this->dispatch($url . 'vote', 'public', ['vote' => 'against'], [], 'POST'));
		$this->assertRefused('mcn_craftlink_action_no_permission', fn() => $this->appeals()->vote($appeal, $other, true));
		$this->assertSame(['cl_judge for'], $this->votes());
	}

	public function test_a_deleted_staff_members_vote_stays_under_their_name(): void
	{
		$appeal = $this->appeals()->open($this->player(), $this->storedPunishment(1), 'Hello');
		foreach (['cl_judge', 'cl_second_judge'] as $name)
		{
			$staff = $this->staff(['handleAppeals'], $name);
			$this->appeals()->vote($appeal, $staff, true);
			$service = \XF::service('XF:User\ContentChange', $staff);
			$service->setupForDelete();
			$this->assertTrue($service->apply()->isCompleted());
		}
		$this->assertSame(['cl_judge for', 'cl_second_judge for'], $this->votes());
	}

	public function test_an_appeal_ends_with_its_punishment(): void
	{
		$user = $this->player();
		$appeal = $this->appeals()->open($user, $this->storedPunishment(1), 'Hello');
		$this->assertSame('open', $this->fresh($appeal)->getState());

		$this->storedPunishment(1, ['lifted' => true]);
		$appeal = $this->fresh($appeal);
		$this->assertSame('ended', $appeal->getState());
		$this->assertFalse(\XF::asVisitor($user, fn() => $appeal->canReply()));
		$this->assertRefused('mcn_craftlink_appeal_closed', fn() => $this->appeals()->reply($appeal, $user, 'Hello?'));

		// Reopened in game, or lifted by mistake
		\XF::db()->update('xf_mcn_craftlink_punishment', ['is_lifted' => 0], '1=1');
		$this->assertSame('open', $this->fresh($appeal)->getState());

		\XF::db()->delete('xf_mcn_craftlink_punishment', '1=1');
		$appeal = $this->fresh($appeal);
		$this->assertSame('ended', $appeal->getState());
		$this->assertSame('Griefing', $appeal->getShownPunishment()->reason);
	}

	public function test_nothing_can_be_opened_while_appeals_are_off(): void
	{
		$user = $this->player();
		$appeal = $this->appeals()->open($user, $this->storedPunishment(1), 'Hello');
		$this->setOption('mcnCraftlinkAppeals', false);

		$this->assertRefused('mcn_craftlink_appeals_off', fn() => $this->appeals()->open($user, $this->storedPunishment(2), 'Hello'));
		$this->actingAs($user);
		$this->assertReplyTemplate($this->dispatch("appeals/{$appeal->appeal_id}/"), 'mcn_craftlink_appeal_view');
	}

	public function test_emails_about_an_appeal_can_be_stopped(): void
	{
		$user = $this->player();
		$one = $this->appeals()->open($user, $this->storedPunishment(1), 'Hello');
		$two = $this->appeals()->open($user, $this->storedPunishment(2), 'Hello');
		$other = $this->player('cl_stranger', self::JEB);

		$stop = fn(User $by) => \XF::service('XF:User\EmailStop', $by);
		$stop($other)->stop("mcn_craftlink_appeal:{$one->appeal_id}");
		$this->assertTrue($this->fresh($one)->email, "someone else's link does nothing");
		$stop($user)->stop("mcn_craftlink_appeal:{$one->appeal_id}");
		$this->assertSame([false, true], [$this->fresh($one)->email, $this->fresh($two)->email]);
		$stop($user)->stop('mcn_craftlink_appeal');
		$this->assertFalse($this->fresh($two)->email);
	}

	/** What a game server answers to the action, as the key that holds its job. */
	private function answer(Action $action, string $code, ?string $reason = null): void
	{
		\XF::db()->update('xf_mcn_craftlink_job', ['claimed_by' => 900001], 'job_id = ?', $action->job_id);
		$this->assertTrue(\XF::repository('MinecraftCitiesNetwork\craftlink:ActionRepository')->finish($action->job_id, 900001,
			['code' => $code, 'reason' => $reason, 'warnings' => [], 'punishment' => null]));
	}

	/** An open appeal of punishment 1, with a server that can act on it. */
	private function opened(?User $player = null): Appeal
	{
		$this->serverCanAct();
		return $this->appeals()->open($player ?: $this->player(), $this->storedPunishment(1), 'Hello');
	}

	private function playerAlerts(Appeal $appeal): array
	{
		return \XF::db()->fetchAllColumn("SELECT action FROM xf_user_alert WHERE content_type = 'mcn_craftlink_appeal' AND alerted_user_id = ? ORDER BY alert_id", $appeal->user_id);
	}

	public function test_accepting_by_lifting_waits_for_the_server(): void
	{
		$appeal = $this->opened();
		$staff = $this->staff(['handleAppeals', 'liftPunishments'], 'cl_judge');
		$action = $this->appeals()->accept($appeal, $staff, 'lift', [], 'Welcome back');

		$appeal = $this->fresh($appeal);
		$this->assertSame(['open', $appeal->appeal_id], [$appeal->state, $action->appeal_id]);
		$this->assertNotNull($appeal->Punishment->getPendingAction());
		$this->assertSame(['reply'], $this->playerAlerts($appeal));
		$this->assertRefused('mcn_craftlink_action_pending', fn() => $this->appeals()->deny($appeal, $staff, ''));

		$this->answer($action, 'done');
		$appeal = $this->fresh($appeal);
		$this->assertSame(['accepted', 'lifted', 'cl_judge', \XF::$time], [$appeal->state, $appeal->outcome, $appeal->decide_username, $appeal->decide_date]);
		$this->assertTrue($appeal->Punishment->is_lifted);
		$this->assertSame(['reply', 'accepted'], $this->playerAlerts($appeal));
	}

	public function test_accepting_by_changing_keeps_the_punishment_active(): void
	{
		$this->fakesMail();
		$appeal = $this->opened();
		$staff = $this->staff(['handleAppeals', 'changePunishmentEnd'], 'cl_judge');
		$action = $this->appeals()->accept($appeal, $staff, 'change', ['end_date' => 4102444800], '');
		$this->assertNoMailSent();
		$this->answer($action, 'done');

		$appeal = $this->fresh($appeal);
		$this->assertSame(['accepted', 'changed', 4102444800], [$appeal->state, $appeal->outcome, $appeal->Decision->new_end_date]);
		$this->assertSame(['active', 4102444800], [$appeal->Punishment->getState(), $appeal->Punishment->end_date]);
		$this->assertMailSentTimes(1);
		$this->assertMailSent(fn($mail) => str_contains($mail->getHtmlBody(), '2100') && str_contains($mail->getHtmlBody(), 'email-stop/')
			&& !str_contains($mail->getHtmlBody(), 'cl_judge') && $mail->getSubject() === 'Your appeal was accepted');
		$this->assertGreaterThan(0, $this->nextDate());
	}

	public function test_a_refused_action_leaves_the_appeal_open(): void
	{
		$appeal = $this->opened();
		$staff = $this->staff(['handleAppeals', 'liftPunishments', 'changePunishmentReason'], 'cl_judge');
		$this->answer($this->appeals()->accept($appeal, $staff, 'lift', [], ''), 'refused', 'failed');
		$this->assertSame('open', $this->fresh($appeal)->getState());

		$action = $this->appeals()->accept($this->fresh($appeal), $staff, 'lift', [], '');
		\XF::db()->update('xf_mcn_craftlink_action', ['expiry_date' => \XF::$time - 1], 'action_id = ?', $action->action_id);
		\XF::repository('MinecraftCitiesNetwork\craftlink:ActionRepository')->expire();
		$this->assertSame('open', $this->fresh($appeal)->getState());

		// Lifted in game meanwhile, so the change did nothing.
		$this->answer($this->appeals()->accept($this->fresh($appeal), $staff, 'change', ['reason' => 'Other'], ''), 'already_lifted');
		$this->assertSame(['open', 'ended'], [$this->fresh($appeal)->state, $this->fresh($appeal)->getState()]);
		$this->assertSame([], $this->playerAlerts($appeal));
	}

	public function test_a_late_answer_does_not_undo_a_decision(): void
	{
		$appeal = $this->opened();
		$staff = $this->staff(['handleAppeals', 'changePunishmentReason'], 'cl_judge');
		$action = $this->appeals()->accept($appeal, $staff, 'change', ['reason' => 'Other'], '');
		\XF::db()->update('xf_mcn_craftlink_action', ['expiry_date' => \XF::$time - 1], 'action_id = ?', $action->action_id);
		$this->appeals()->deny($this->fresh($appeal), $staff, '');
		$this->answer($action, 'done');
		$this->assertSame('denied', $this->fresh($appeal)->state);
	}

	public function test_accepting_needs_the_permission_for_each_part(): void
	{
		$appeal = $this->opened();
		$parts = ['liftPunishments' => ['lift', []], 'changePunishmentReason' => ['change', ['reason' => 'Other']], 'changePunishmentEnd' => ['change', ['end_date' => 4102444800]]];
		foreach (array_keys($parts) as $i => $held)
		{
			// Without the portal's permission: an appeal's own page doesn't need it.
			$staff = $this->staff(['handleAppeals', $held], "cl_judge$i");
			$this->setVisitorPermissions($staff, ['mcnCraftlink' => ['handleAppeals' => true, $held => true]]);
			$this->assertTrue(\XF::asVisitor($staff, fn() => $this->fresh($appeal)->canAccept()));
			foreach ($parts as $needed => [$action, $changes])
			{
				if ($needed !== $held)
				{
					$this->assertRefused('mcn_craftlink_action_no_permission', fn() => $this->appeals()->accept($this->fresh($appeal), $staff, $action, $changes, ''));
				}
			}
		}
		$none = $this->staff(['handleAppeals'], 'cl_reader');
		$this->assertFalse(\XF::asVisitor($none, fn() => $this->fresh($appeal)->canAccept()));
		$this->assertTrue(\XF::asVisitor($none, fn() => $this->fresh($appeal)->canDeny()));
		$lifter = $this->staff(['liftPunishments'], 'cl_lifter');
		$this->assertRefused('mcn_craftlink_action_no_permission', fn() => $this->appeals()->accept($this->fresh($appeal), $lifter, 'lift', [], ''));
		$this->assertSame(0, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_action'));
	}

	public function test_accepting_with_nothing_changed_is_refused(): void
	{
		$appeal = $this->opened();
		$staff = $this->staff(['handleAppeals', 'liftPunishments', 'changePunishmentReason'], 'cl_judge');
		$this->assertRefused('mcn_craftlink_action_nothing', fn() => $this->appeals()->accept($appeal, $staff, 'change', ['reason' => 'Griefing'], 'Done'));
		$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_message'), 'the message was not posted either');
	}

	public function test_nobody_decides_their_own_appeal(): void
	{
		$all = ['mcnCraftlink' => ['handleAppeals' => true, 'liftPunishments' => true, 'viewPunishments' => true]];
		$owner = $this->player('cl_mod_banned', self::NOTCH, $all);
		$appeal = $this->opened($owner);
		$check = function (User $user) use ($appeal)
		{
			$appeal = $this->fresh($appeal);
			$this->assertRefused('mcn_craftlink_action_no_permission', fn() => $this->appeals()->deny($appeal, $user, ''));
			$this->assertRefused('mcn_craftlink_action_no_permission', fn() => $this->appeals()->accept($appeal, $user, 'lift', [], ''));
			$this->assertFalse(\XF::asVisitor($user, fn() => $appeal->canAccept() || $appeal->canDeny()));
		};
		$check($owner);

		// Nor from another account that now has the punished Minecraft account.
		\XF::db()->delete('xf_mcn_craftlink_link', '1=1');
		$check($this->player('cl_mod_second', self::NOTCH, $all));
	}

	public function test_reopening_clears_the_cooldown(): void
	{
		$appeal = $this->opened();
		$staff = $this->staff(['handleAppeals'], 'cl_judge');
		$this->assertRefused('mcn_craftlink_appeal_not_denied', fn() => $this->appeals()->reopen($appeal, $staff));
		$this->appeals()->deny($appeal, $staff, 'No');
		$this->assertGreaterThan(0, $this->nextDate());
		$this->assertRefused('mcn_craftlink_appeal_closed', fn() => $this->appeals()->reply($this->fresh($appeal), $staff, 'Hm'));

		$this->appeals()->reopen($this->fresh($appeal), $staff);
		$reopened = $this->fresh($appeal);
		$this->assertSame(['open', 0, '', false], [$reopened->state, $reopened->decide_date, $reopened->decide_username, $reopened->awaiting_staff]);
		$this->assertSame(0, $this->nextDate());
		$this->assertSame(['denied', 'reopened'], $this->playerAlerts($appeal));

		$this->appeals()->deny($reopened, $staff, '');
		$this->setOption('mcnCraftlinkAppealCooldown', 0);
		$this->appeals()->open($reopened->User, $reopened->Punishment, 'Again');
		$this->assertRefused('mcn_craftlink_appeal_already_open', fn() => $this->appeals()->reopen($this->fresh($appeal), $staff));
	}

	public function test_the_count_leaves_out_ended_and_answered_appeals(): void
	{
		$user = $this->player();
		$first = $this->appeals()->open($user, $this->storedPunishment(1), 'One');
		$this->appeals()->open($user, $this->storedPunishment(2), 'Two');
		$this->appeals()->open($user, $this->storedPunishment(3), 'Three');
		$this->assertSame(0, $user->getCraftLinkAppealCount());
		// Only now, because accounts in the same groups share the permissions set here.
		$staff = $this->staff(['handleAppeals'], 'cl_judge');
		$this->assertSame(3, $staff->getCraftLinkAppealCount());

		$this->appeals()->reply($first, $staff, 'Why?');
		$this->storedPunishment(2, ['lifted' => true]);
		$this->assertSame(1, $staff->getCraftLinkAppealCount());
		\XF::db()->update('xf_mcn_craftlink_punishment', ['end_date' => \XF::$time - 1], 'source_id = 3');
		$this->assertSame(0, $staff->getCraftLinkAppealCount());

		$this->actingAs($staff, ['mcnCraftlink' => ['handleAppeals' => true]]);
		$this->assertReplyParam($this->dispatch('appeals/manage'), 'appeals');
		$this->actingAs($user, ['mcnCraftlink' => []]);
		$this->assertReplyIsError($this->dispatch('appeals/manage'), 403);
	}

	public function test_an_unconfirmed_address_gets_no_email(): void
	{
		$this->fakesMail();
		$user = $this->player();
		$staff = $this->staff(['handleAppeals'], 'cl_judge');
		$appeal = $this->appeals()->open($user, $this->storedPunishment(1), 'Hello');
		foreach ([['user_state' => 'email_confirm'], ['user_state' => 'valid', 'is_banned' => true]] as $values)
		{
			array_walk($values, fn($value, $column) => $user->setTrusted($column, $value));
			$this->appeals()->reply($appeal, $staff, 'Why?');
		}
		$this->assertNoMailSent();

		$user->setTrusted('is_banned', false);
		$this->appeals()->reply($appeal, $staff, 'Why <b>then</b>?');
		$this->assertMailSentTimes(1);
		$this->assertMailSent(fn($mail) => str_contains($mail->getHtmlBody(), 'Why &lt;b&gt;then&lt;/b&gt;?'));
		$appeal->email = false;
		$this->appeals()->reply($appeal, $staff, 'And?');
		$this->assertMailSentTimes(1);
	}

	public function test_the_account_menu_links_to_appeals_only_for_members_who_need_it(): void
	{
		$player = $this->player();
		$this->assertFalse($player->hasCraftLinkAppeals(), 'nothing to appeal');
		$this->storedPunishment(1, ['type' => 'kick']);
		$this->assertFalse($player->hasCraftLinkAppeals(), 'a kick is over at once');
		$this->storedPunishment(2);
		$this->assertTrue($player->hasCraftLinkAppeals(), 'an active punishment');
		$this->setOptions(['mcnCraftlinkAppeals' => false]);
		$this->assertFalse($player->hasCraftLinkAppeals(), 'appeals are off');

		$this->setOptions(['mcnCraftlinkAppeals' => true]);
		$this->appeals()->open($player, $this->freshPunishment(2), 'Please');
		$this->storedPunishment(2, ['lifted' => true]);
		$this->assertTrue($player->hasCraftLinkAppeals(), 'an earlier appeal');
		$this->assertFalse($this->player('cl_nobody', self::JEB)->hasCraftLinkAppeals(), 'somebody else');
	}
}
