<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Service\AppealForm;
use Tests\TestCase;
use XF\Entity\User;
use XF\PrintableException;

/** Appeals written with a form from Advanced Forms. */
class AppealFormTest extends TestCase
{
	use UsesDatabaseTransactions;

	/** @var int[] the questions' ids, in the order they were given */
	private array $ids = [];

	protected function setUp(): void
	{
		parent::setUp();
		if (!\XF::isAddOnActive('Snog/Forms'))
		{
			$this->markTestSkipped('Advanced Forms is not installed.');
		}
		$this->setOptions(['mcnCraftlinkAppeals' => true, 'mcnCraftlinkAppealCooldown' => 14, 'mcnCraftlinkAppealForm' => 0]);
	}

	/** Makes a form, turned off in Advanced Forms, and picks it. A question's 'under' is [index of its parent, answer]. */
	private function pickForm(array $questions): int
	{
		$db = \XF::db();
		$db->insert('xf_snog_forms_forms', ['position' => 'Appeal', 'active' => 0, 'subject' => 'Appeal', 'user_criteria' => '[]'] + $this->blanks('xf_snog_forms_forms'));
		$formId = (int) $db->lastInsertId();
		$this->ids = [];
		$children = [];
		foreach ($questions AS $i => $question)
		{
			$under = $question['under'] ?? null;
			unset($question['under']);
			$db->insert('xf_snog_forms_questions', $question + ['posid' => $formId, 'display' => $i + 1, 'text' => "Question $i",
				'conditional' => $under ? $this->ids[$under[0]] : 0, 'conanswer' => $under[1] ?? '', 'hasconditional' => '[]', 'type_data' => '[]']
				+ $this->blanks('xf_snog_forms_questions'));
			$this->ids[] = (int) $db->lastInsertId();
			if ($under)
			{
				$children[$under[0]][] = end($this->ids);
			}
		}
		foreach ($children AS $parent => $ids)
		{
			$db->update('xf_snog_forms_questions', ['hasconditional' => json_encode($ids)], 'questionid = ?', $this->ids[$parent]);
		}
		\XF::em()->clearEntityCache();
		$this->setOptions(['mcnCraftlinkAppealForm' => $formId]);
		return $formId;
	}

	/** An empty value for each column that must have one. */
	private function blanks(string $table): array
	{
		$blanks = [];
		foreach (\XF::db()->fetchAll("SHOW COLUMNS FROM $table") AS $column)
		{
			if ($column['Null'] === 'NO' && $column['Default'] === null && $column['Extra'] === '')
			{
				$blanks[$column['Field']] = preg_match('/int|decimal|float|double/', $column['Type']) ? 0 : '';
			}
		}
		return $blanks;
	}

	private function service(): AppealForm
	{
		return \XF::service('MinecraftCitiesNetwork\craftlink:AppealForm');
	}

	/** The answers by question number, as they'd be stored, or the errors as text. */
	private function answers(array $given, int $files = 0): array
	{
		$input = [];
		foreach ($given AS $i => $answer)
		{
			$input[$this->ids[$i]] = $answer;
		}
		$errors = [];
		$answers = $this->service()->answers($this->service()->current(), $input, $files, $errors);
		return $errors ? ['errors' => array_map('strval', $errors)] : array_map(fn(array $a) => [$a['question'], $a['answer']], $answers);
	}

	private function player(string $name = 'cl_punished'): User
	{
		$user = $this->createUserAccount($name, ['email' => md5($name) . '@example.com']);
		$this->setVisitorPermissions($user, []);
		$this->linkUser($user, self::NOTCH, 'Notch');
		return $user;
	}

	public function test_without_a_usable_form_there_is_the_text_field(): void
	{
		$this->assertNull($this->service()->current());
		$this->pickForm([]);
		$this->assertNull($this->service()->current(), 'no questions');
		$formId = $this->pickForm([['type' => 'text']]);
		$this->assertNotNull($this->service()->current(), 'a form that is turned off still works');
		\XF::db()->delete('xf_snog_forms_forms', 'posid = ?', $formId);
		\XF::em()->clearEntityCache();
		$this->assertNull($this->service()->current(), 'deleted');
	}

	public function test_each_type_is_stored_as_text(): void
	{
		$this->pickForm([
			['type' => 'text', 'text' => '[B]Rule[/B] broken'], ['type' => 'multiline_text'], ['type' => 'yes_no'],
			['type' => 'radio', 'expected' => "First\r\nSecond"], ['type' => 'checkboxes', 'expected' => "A\nB\nC"],
			['type' => 'select', 'expected' => "One\nTwo"], ['type' => 'checkbox', 'expected' => 'I agree'],
			['type' => 'header_phrase', 'text' => 'Heading'], ['type' => 'wysiwyg'], ['type' => 'spinbox'], ['type' => 'date_input'],
		]);
		$answers = $this->answers([0 => ' <b>x</b> ', 1 => "a\r\nb", 2 => '1', 3 => '2', 4 => ['1', '3'], 5 => '1', 6 => 'anything', 8 => '[B]bold[/B]', 9 => '4', 10 => '2026-12-22']);
		$this->assertSame(['Rule broken', '<b>x</b>'], $answers[0]);
		$this->assertSame(["a\nb", 'Yes', 'Second', 'A, C', 'One', 'Yes', 'bold', '4'], array_column(array_slice($answers, 1, 8), 1));
		$this->assertStringContainsString('2026', $answers[9][1]);
		$this->assertCount(10, $answers, 'a heading is left out');
	}

	public function test_a_filled_in_minecraft_name_cant_be_forged(): void
	{
		$this->pickForm([['type' => 'text', 'defanswer' => '{minecraft_name}']]);
		$answer = fn() => $this->answers([0 => 'Someone else'])[0][1];
		$this->assertSame('Notch', \XF::asVisitor($this->player(), $answer));
		$this->assertSame('Someone else', $answer(), 'without a linked account it is an ordinary question');
	}

	public function test_required_answers_are_required(): void
	{
		$this->pickForm([['type' => 'text', 'error' => 'Say something'], ['type' => 'radio', 'expected' => "A\nB", 'error' => 'Pick one'], ['type' => 'text']]);
		$this->assertSame(['errors' => ['Say something', 'Pick one']], $this->answers([]));
		$this->assertSame(['errors' => ['Say something', 'Pick one']], $this->answers([0 => '   ', 1 => '9']), 'blank, and a choice that does not exist');
		$this->assertSame(['errors' => ['Say something']], $this->answers([0 => ['a' => 'b'], 1 => '1']), 'not text at all');
		$this->assertSame([['Question 0', 'x'], ['Question 1', 'A'], ['Question 2', '']], $this->answers([0 => 'x', 1 => '1']));
	}

	public function test_nothing_answered_is_refused(): void
	{
		$this->pickForm([['type' => 'text'], ['type' => 'text']]);
		$this->assertArrayHasKey('errors', $this->answers([]));
	}

	public function test_a_long_answer_is_refused(): void
	{
		$this->pickForm([['type' => 'multiline_text']]);
		$this->assertArrayHasKey('errors', $this->answers([0 => str_repeat('x', AppealForm::MAX_ANSWER + 1)]));
		$this->assertArrayNotHasKey('errors', $this->answers([0 => str_repeat('é', AppealForm::MAX_ANSWER)]));
	}

	public function test_follow_up_questions_count_only_when_due(): void
	{
		$this->pickForm([
			['type' => 'radio', 'expected' => "Mistake\nEvidence", 'error' => 'Why?'],
			['type' => 'yes_no', 'under' => [0, '2'], 'error' => 'Video?'],
			['type' => 'text', 'under' => [1, '1'], 'error' => 'Link?'],
		]);
		$this->assertSame([['Question 0', 'Mistake']], $this->answers([0 => '1', 1 => '1', 2 => 'sent anyway']));
		$this->assertSame(['errors' => ['Video?']], $this->answers([0 => '2']));
		$this->assertSame(['errors' => ['Link?']], $this->answers([0 => '2', 1 => '1']));
		$this->assertSame([['Question 0', 'Evidence'], ['Question 1', 'No']], $this->answers([0 => '2', 1 => '2']));
	}

	public function test_a_required_file(): void
	{
		$this->pickForm([['type' => 'text'], ['type' => 'file_upload', 'error' => 'Add the image']]);
		$this->assertSame(['errors' => ['Add the image']], $this->answers([0 => 'x']));
		$this->assertSame([['Question 0', 'x'], ['Question 1', '']], $this->answers([0 => 'x'], 1));
	}

	public function test_types_without_a_meaning_here_are_left_out(): void
	{
		$formId = $this->pickForm([['type' => 'text'], ['type' => 'forum_select', 'text' => 'Which forum', 'error' => 'Pick'], ['type' => 'billable_row', 'error' => 'Pay']]);
		$this->assertSame([['Question 0', 'x']], $this->answers([0 => 'x']));
		$this->assertSame(['Which forum', 'Question 2'], $this->service()->unsupported($formId));
	}

	public function test_old_appeals_keep_their_questions_and_nothing_is_posted(): void
	{
		$formId = $this->pickForm([['type' => 'text', 'text' => 'Why?']]);
		$counts = fn() => [$this->dbValue('SELECT COUNT(*) FROM xf_thread'), $this->dbValue('SELECT COUNT(*) FROM xf_conversation_master'), $this->dbValue('SELECT COUNT(*) FROM xf_snog_forms_logs')];
		$before = $counts();
		$player = $this->player();
		$appeal = \XF::service('MinecraftCitiesNetwork\craftlink:Appeals')->open($player, $this->storedPunishment(1), '', [['question' => 'Why?', 'answer' => 'Because']]);
		\XF::db()->update('xf_snog_forms_questions', ['text' => 'Changed'], 'posid = ?', $formId);
		\XF::em()->clearEntityCache();
		$message = \XF::em()->findOne('MinecraftCitiesNetwork\craftlink:AppealMessage', ['appeal_id' => $appeal->appeal_id]);
		$this->assertSame([['question' => 'Why?', 'answer' => 'Because']], $message->answers);
		$this->assertSame($before, $counts());
	}

	public function test_an_appeal_needs_a_message_or_answers(): void
	{
		$player = $this->player();
		$this->expectException(PrintableException::class);
		\XF::service('MinecraftCitiesNetwork\craftlink:Appeals')->open($player, $this->storedPunishment(1), '');
	}

	public function test_only_the_player_and_staff_can_open_a_file(): void
	{
		$this->pickForm([['type' => 'file_upload']]);
		$player = $this->player();
		$punishment = $this->storedPunishment(1);
		$hash = md5('cl_file');
		\XF::db()->insert('xf_attachment_data', ['user_id' => $player->user_id, 'upload_date' => \XF::$time, 'filename' => 'cake.png', 'file_size' => 5, 'file_hash' => $hash] + $this->blanks('xf_attachment_data'));
		\XF::db()->insert('xf_attachment', ['data_id' => \XF::db()->lastInsertId(), 'content_type' => 'mcn_craftlink_message', 'content_id' => 0,
			'attach_date' => \XF::$time, 'temp_hash' => $hash, 'unassociated' => 1, 'view_count' => 0] + $this->blanks('xf_attachment'));
		$attachmentId = (int) \XF::db()->lastInsertId();
		$appeal = \XF::service('MinecraftCitiesNetwork\craftlink:Appeals')->open($player, $punishment, '', [['question' => 'Cake', 'answer' => '', 'files' => true]], $hash);
		\XF::em()->clearEntityCache();

		$this->assertSame('1', (string) $this->dbValue('SELECT attach_count FROM xf_mcn_craftlink_appeal_message WHERE appeal_id = ?', $appeal->appeal_id));
		$can = fn(User $user) => \XF::asVisitor($user, fn() => \XF::em()->find('XF:Attachment', $attachmentId)->canView());
		$other = $this->createUserAccount('cl_nosy', ['email' => 'nosy@example.com']);
		$this->setVisitorPermissions($other, []);
		$this->assertNotSame($player->user_id, $other->user_id);
		$this->assertTrue($can($player));
		$this->assertFalse($can($other));
		$this->assertFalse($can(\XF::repository('XF:User')->getGuestUser()));
		// Last, because accounts in the same groups share the permissions set here.
		$this->assertTrue($can($this->staff(['handleAppeals'])));
	}

	public function test_only_someone_who_may_appeal_now_can_upload(): void
	{
		$handler = \XF::repository('XF:Attachment')->getAttachmentHandler('mcn_craftlink_message');
		$player = $this->player();
		$context = ['punishment_id' => $this->storedPunishment(1)->punishment_id];
		$can = fn(User $user) => \XF::asVisitor($user, fn() => $handler->canManageAttachments($context));
		$this->assertFalse($can($player), 'no form');
		$this->pickForm([['type' => 'text']]);
		$this->assertFalse($can($player), 'a form without files');
		$this->pickForm([['type' => 'file_upload']]);
		$this->assertTrue($can($player));
		$this->assertFalse($can(\XF::repository('XF:User')->getGuestUser()));
		\XF::service('MinecraftCitiesNetwork\craftlink:Appeals')->open($player, $this->freshPunishment(1), 'x');
		$this->assertFalse($can($player), 'already open');
	}
}
