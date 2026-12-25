<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Service\Appeals;
use Tests\TestCase;
use XF\Entity\User;

/** What a staff bot can read of appeals, and who can vote through it. See docs/bot-api.md. */
class AppealsTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const HANDLES = ['mcnCraftlink' => ['handleAppeals' => true]];

	private User $player;

	private User $judge;

	private Appeal $appeal;

	protected function setUp(): void
	{
		parent::setUp();
		$this->setOptions(['mcnCraftlinkAppeals' => true, 'mcnCraftlinkAppealCooldown' => 14]);
		$this->player = $this->createUserAccount('cl_punished', ['email' => 'punished@example.com']);
		$this->linkUser($this->player, self::NOTCH, 'Notch');
		$this->judge = $this->staff(['handleAppeals'], 'cl_judge');
		$this->appeal = $this->appeals()->open($this->player, $this->storedPunishment(1), "It wasn't me");
		$this->actingAsBot($this->judge);
	}

	private function appeals(): Appeals
	{
		return \XF::service('MinecraftCitiesNetwork\craftlink:Appeals');
	}

	/** Calls as this member, with a key that can only reach appeals. */
	private function actingAsBot(User $user, array $permissions = self::HANDLES, array $key = []): void
	{
		$this->actingAs($user, $permissions + ['general' => ['view' => true]]);
		$this->actingAsApiKey($key + ['is_super_user' => false, 'allow_all_scopes' => false, 'scopes' => ['craftlink:appeals']]);
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:Appeal');
	}

	private function get(string $path = 'appeals', array $input = []): array
	{
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:Appeal');
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:Punishment');
		return $this->apiBody($this->api('GET', $path, $input));
	}

	private function one(): array
	{
		return $this->get("appeals/{$this->appeal->appeal_id}")['appeal'];
	}

	private function vote($vote, ?int $id = null)
	{
		return $this->api('POST', 'appeals/' . ($id ?? $this->appeal->appeal_id) . '/vote', ['vote' => $vote]);
	}

	public function test_the_list_has_what_a_card_shows(): void
	{
		$body = $this->get();
		$this->assertSame(1, $body['pagination']['total']);
		$appeal = $body['appeals'][0];
		$this->assertStringEndsWith("appeals/{$this->appeal->appeal_id}/", $appeal['url']);
		unset($appeal['url']);
		$this->assertSame([
			'id' => $this->appeal->appeal_id,
			'state' => 'open',
			'outcome' => null,
			'player' => ['uuid' => self::NOTCH, 'name' => 'Notch', 'forum_name' => 'cl_punished'],
			'punishment' => ['type' => 'ban', 'reason' => 'Griefing', 'started_at' => 1798761600, 'ends_at' => null],
			'opened_at' => \XF::$time,
			'decided_at' => null,
			'waiting_for' => 'staff',
			'message_count' => 1,
			'votes' => ['for' => 0, 'against' => 0],
			'your_vote' => null,
			'can_vote' => true,
			'actions' => null,
			'pending_action' => null,
		], $appeal);
	}

	public function test_one_appeal_has_its_messages(): void
	{
		$this->appeals()->reply($this->appeal, $this->judge, 'Tell me more');
		$appeal = $this->one();
		$this->assertSame(['player', 2], [$appeal['waiting_for'], $appeal['message_count']]);
		$this->assertSame([
			['author' => 'cl_punished', 'is_staff' => false, 'sent_at' => \XF::$time, 'text' => "It wasn't me", 'answers' => [], 'files' => [], 'attachments' => []],
			['author' => 'cl_judge', 'is_staff' => true, 'sent_at' => \XF::$time, 'text' => 'Tell me more', 'answers' => [], 'files' => [], 'attachments' => []],
		], $appeal['messages']);
	}

	/** Stores a file's rows, not the file itself: a real download is a browser test. */
	private function file(string $type, int $contentId): int
	{
		$db = \XF::db();
		$row = function (string $table, array $values) use ($db): int
		{
			foreach ($db->fetchAll("SHOW COLUMNS FROM $table") AS $column)
			{
				if ($column['Null'] === 'NO' && $column['Default'] === null && $column['Extra'] === '')
				{
					$values += [$column['Field'] => preg_match('/int|decimal|float|double/', $column['Type']) ? 0 : ''];
				}
			}
			$db->insert($table, $values);
			return (int) $db->lastInsertId();
		};
		$data = $row('xf_attachment_data', ['filename' => 'proof.png', 'file_size' => 48213, 'file_hash' => md5("$type $contentId")]);
		return $row('xf_attachment', ['data_id' => $data, 'content_type' => $type, 'content_id' => $contentId, 'attach_date' => \XF::$time,
			'temp_hash' => $contentId ? '' : 'cl_unsent', 'unassociated' => $contentId ? 0 : 1]);
	}

	private function messageOf(Appeal $appeal): int
	{
		return (int) $this->dbValue('SELECT MIN(message_id) FROM xf_mcn_craftlink_appeal_message WHERE appeal_id = ?', $appeal->appeal_id);
	}

	public function test_files_are_listed_with_what_a_download_needs(): void
	{
		$id = $this->file('mcn_craftlink_message', $this->messageOf($this->appeal));
		\XF::db()->update('xf_mcn_craftlink_appeal_message', ['attach_count' => 1], '1=1');
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:AppealMessage');
		$message = $this->one()['messages'][0];
		$this->assertSame(['proof.png'], $message['files']);
		$this->assertSame([['id' => $id, 'name' => 'proof.png', 'size' => 48213]], $message['attachments']);
	}

	public function test_only_files_of_that_appeal_can_be_downloaded(): void
	{
		$other = $this->createUserAccount('cl_other_player', ['email' => 'other_player@example.com']);
		$this->linkUser($other, self::JEB, 'jeb_');
		$others = $this->appeals()->open($other, $this->storedPunishment(2, ['uuid' => self::JEB, 'name' => 'jeb_']), 'Me too');
		$own = $this->file('mcn_craftlink_message', $this->messageOf($this->appeal));
		$not = [
			'another appeal' => $this->file('mcn_craftlink_message', $this->messageOf($others)),
			'a post with the same number' => $this->file('post', $this->messageOf($this->appeal)),
			'not sent yet' => $this->file('mcn_craftlink_message', 0),
			'unknown' => 999999999,
			'none' => 0,
		];
		$path = "appeals/{$this->appeal->appeal_id}/file";
		$get = fn(int $file) => $this->api('GET', $path, ['file_id' => $file]);
		foreach ([false, true] as $bypass)
		{
			$this->actingAsBot($this->judge, self::HANDLES, ['is_super_user' => $bypass]);
			\XF::setApiBypassPermissions($bypass);
			try
			{
				foreach ($not as $what => $file)
				{
					$this->assertSame(404, $get($file)->getResponseCode(), $what);
				}
				// Its own is found, and only fails because this test stores no real file. XenForo sends it as a 400.
				$this->assertApiError($get($own), 200, 'attachment_cannot_be_shown_at_this_time');
			}
			finally
			{
				\XF::setApiBypassPermissions(false);
			}
		}

		$nobody = $this->createUserAccount('cl_nobody', ['email' => 'nobody@example.com']);
		$this->actingAsBot($nobody, ['mcnCraftlink' => []]);
		$this->assertApiError($get($own), 403, 'craftlink_no_permission');
		$this->actingAsBot($this->player);
		$this->assertApiError($get($own), 403, 'craftlink_no_permission');
		$this->actingAsBot($this->judge, self::HANDLES, ['scopes' => ['craftlink:server']]);
		$this->assertApiError($get($own), 403, 'missing_scope');
	}

	public function test_the_answers_to_a_form_are_listed(): void
	{
		\XF::db()->update('xf_mcn_craftlink_appeal_message', ['message' => '', 'answers' => json_encode([
			['question' => 'What happened?', 'answer' => 'Nothing'], ['question' => 'Proof', 'answer' => '', 'files' => true]])], '1=1');
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:AppealMessage');
		$this->assertSame([['question' => 'What happened?', 'answer' => 'Nothing'], ['question' => 'Proof', 'answer' => '']],
			$this->one()['messages'][0]['answers']);
	}

	public function test_staff_names_need_their_permission(): void
	{
		$this->appeals()->reply($this->appeal, $this->staff(['handleAppeals'], 'cl_other_judge'), 'Hello');
		$this->actingAsBot($this->judge);
		$this->assertSame((string) \XF::phrase('mcn_craftlink_staff'), $this->one()['messages'][1]['author']);
		$this->actingAsBot($this->judge, ['mcnCraftlink' => ['handleAppeals' => true, 'viewPunishmentStaff' => true]]);
		$this->assertSame('cl_other_judge', $this->one()['messages'][1]['author']);
	}

	public function test_the_list_drops_what_is_over_but_it_can_still_be_read(): void
	{
		$id = $this->appeal->appeal_id;
		\XF::db()->update('xf_mcn_craftlink_appeal', ['state' => 'accepted', 'outcome' => 'changed', 'decide_date' => \XF::$time], 'appeal_id = ?', $id);
		$this->assertSame([], $this->get()['appeals']);
		$found = $this->one();
		$this->assertSame(['accepted', 'changed', \XF::$time, null, false],
			[$found['state'], $found['outcome'], $found['decided_at'], $found['waiting_for'], $found['can_vote']]);
	}

	public function test_an_appeal_whose_punishment_is_over_has_ended(): void
	{
		\XF::db()->update('xf_mcn_craftlink_punishment', ['is_lifted' => 1], '1=1');
		$this->assertSame([], $this->get()['appeals']);
		$appeal = $this->one();
		$this->assertSame(['ended', null, false], [$appeal['state'], $appeal['waiting_for'], $appeal['can_vote']]);
		$this->assertApiError($this->vote('for'), 409, 'craftlink_appeal_closed');
	}

	public function test_a_vote_is_cast_changed_and_taken_back(): void
	{
		foreach (['for' => [1, 0, 'for'], 'against' => [0, 1, 'against'], 'none' => [0, 0, null]] as $vote => [$for, $against, $own])
		{
			$appeal = $this->apiBody($this->vote($vote))['appeal'];
			$this->assertSame([['for' => $for, 'against' => $against], $own], [$appeal['votes'], $appeal['your_vote']]);
			$this->assertSame($own, $this->one()['your_vote']);
		}
		foreach (['', 'yes', 'For', ['for']] as $vote)
		{
			$this->assertApiError($this->vote($vote), 400, 'craftlink_invalid_vote');
		}
	}

	public function test_only_those_who_handle_the_appeal_can_read_it_or_vote(): void
	{
		$id = $this->appeal->appeal_id;
		$nobody = $this->createUserAccount('cl_nobody', ['email' => 'nobody@example.com']);
		$this->actingAsBot($nobody, ['mcnCraftlink' => []]);
		$this->assertApiError($this->api('GET', 'appeals'), 403, 'craftlink_no_permission');
		$this->assertApiError($this->api('GET', "appeals/$id"), 403, 'craftlink_no_permission');
		$this->assertApiError($this->vote('for'), 403, 'craftlink_no_permission');

		// The player, though staff: the votes on their own appeal stay hidden from them.
		$this->actingAsBot($this->player);
		$this->assertSame([], $this->get()['appeals']);
		$this->assertApiError($this->api('GET', "appeals/$id"), 403, 'craftlink_no_permission');
		$this->assertApiError($this->vote('for'), 403, 'craftlink_no_permission');
		$this->assertSame('0', (string) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_vote'));
	}

	public function test_a_guest_can_do_nothing(): void
	{
		$this->actingAsGuest(['general' => ['view' => true]]);
		$this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false, 'scopes' => ['craftlink:appeals']]);
		$this->assertApiError($this->api('GET', 'appeals'), 403, 'craftlink_no_permission');
		$this->assertApiError($this->vote('for'), 403, 'craftlink_no_permission');
	}

	/** The bot reads as whatever member its key acts for, perhaps without any permission. It never votes for one. */
	public function test_bypassing_permissions_reads_but_does_not_vote(): void
	{
		$nobody = $this->createUserAccount('cl_nobody', ['email' => 'nobody@example.com']);
		$this->actingAsBot($nobody, ['mcnCraftlink' => []], ['is_super_user' => true]);
		\XF::setApiBypassPermissions(true);
		try
		{
			$this->assertCount(1, $this->get()['appeals']);
			$this->assertFalse($this->one()['can_vote']);
			$this->assertApiError($this->vote('for'), 403, 'craftlink_no_permission');
		}
		finally
		{
			\XF::setApiBypassPermissions(false);
		}
	}

	/** XenForo doesn't check this itself for a key that bypasses permissions. */
	public function test_a_banned_staff_member_cannot_vote_through_a_bypassing_key(): void
	{
		$this->judge->setTrusted('is_banned', true);
		$this->actingAsBot($this->judge, self::HANDLES, ['is_super_user' => true]);
		\XF::setApiBypassPermissions(true);
		try
		{
			$this->assertReplyIsError($this->vote('for'));
			$this->assertSame('0', (string) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_vote'));
		}
		finally
		{
			\XF::setApiBypassPermissions(false);
		}
	}

	public function test_a_key_needs_the_scope(): void
	{
		$this->actingAsBot($this->judge, self::HANDLES, ['scopes' => ['craftlink:server']]);
		$this->assertApiError($this->api('GET', 'appeals'), 403, 'missing_scope');
		$this->actingAsBot($this->judge);
		$this->assertApiError($this->api('GET', 'handshake'), 403, 'missing_scope');
	}

	public function test_an_appeal_that_is_not_there(): void
	{
		$this->assertApiError($this->api('GET', 'appeals/999999999'), 404, 'craftlink_appeal_not_found');
		$this->assertApiError($this->vote('for', 999999999), 404, 'craftlink_appeal_not_found');
	}
}
