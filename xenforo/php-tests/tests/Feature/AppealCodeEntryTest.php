<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Repository\AppealCodeRepository;
use Tests\TestCase;
use XF\PrintableException;

/** Typing the code from a ban screen, and what it then allows. */
class AppealCodeEntryTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const HOME = '2001:db8:1:2::1';

	protected function setUp(): void
	{
		parent::setUp();
		$this->setOptions(['mcnCraftlinkAppeals' => true, 'mcnCraftlinkAppealCooldown' => 14, 'mcnCraftlinkAppealForm' => 0]);
	}

	private function codes(): AppealCodeRepository
	{
		return \XF::repository('MinecraftCitiesNetwork\craftlink:AppealCodeRepository');
	}

	private function issue(string $uuid = self::NOTCH, string $name = 'Notch'): string
	{
		return $this->codes()->issue($uuid, $name, 1);
	}

	/** Whether this address is stopped now. */
	private function stopped(string $typed, string $ip): bool
	{
		try
		{
			$this->codes()->exchange($typed, $ip);
			return false;
		}
		catch (PrintableException $e)
		{
			return true;
		}
	}

	public function test_it_can_be_typed_loosely_and_works_once(): void
	{
		$code = $this->issue();
		$linkCode = $this->codes()->exchange(' ' . strtolower(str_replace('-', '  ', $code)) . ' ', '203.0.113.5');
		$this->assertTrue($linkCode->for_appeal);
		$this->assertSame(self::NOTCH, $linkCode->minecraft_uuid);
		$this->assertNull($this->codes()->exchange($code, '203.0.113.5'));
	}

	public function test_an_expired_one_does_nothing(): void
	{
		$code = $this->issue();
		\XF::db()->update('xf_mcn_craftlink_appeal_code', ['expiry_date' => \XF::$time], '1=1');
		$this->assertNull($this->codes()->exchange($code, '203.0.113.5'));
	}

	public function test_wrong_codes_are_limited_by_home(): void
	{
		$code = $this->issue();
		for ($i = 0; $i < 8; $i++)
		{
			$this->assertFalse($this->stopped('BBBB-BBBB', self::HOME));
		}
		$this->assertTrue($this->stopped('BBBB-BBBB', self::HOME));
		$this->assertTrue($this->stopped($code, '2001:db8:1:2:ffff::9'), 'the right one too, from the same home');
		$this->assertFalse($this->stopped('BBBB-BBBB', '2001:db8:1:3::1'), 'the neighbours are not');
		\XF::db()->update('xf_mcn_craftlink_code_attempt', ['attempt_date' => \XF::$time - 301], '1=1');
		$this->assertNotNull($this->codes()->exchange($code, self::HOME), 'after five minutes');
	}

	public function test_right_codes_are_not_counted_and_logins_not_touched(): void
	{
		$logins = $this->dbValue('SELECT COUNT(*) FROM xf_login_attempt');
		for ($i = 0; $i < 10; $i++)
		{
			$this->assertNotNull($this->codes()->exchange($this->issue(), self::HOME));
		}
		$this->codes()->exchange('BBBB-BBBB', self::HOME);
		$this->assertSame($logins, $this->dbValue('SELECT COUNT(*) FROM xf_login_attempt'));
	}

	public function test_an_expired_link_code_from_a_ban_screen_does_not_say_to_type_link(): void
	{
		$code = $this->codes()->exchange($this->issue(), self::HOME);
		$code->expiry_date = \XF::$time - 1;
		$links = \XF::repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		$this->assertSame('mcn_craftlink_appeal_code_wrong', $links->codeProblem($code, 0));
		$code->for_appeal = false;
		$this->assertSame('mcn_craftlink_code_invalid', $links->codeProblem($code, 0));
	}

	public function test_the_link_page_refuses_a_short_code(): void
	{
		$code = $this->issue();
		$user = $this->createUserAccount('cl_new', ['email' => 'new@example.com']);
		$this->actingAs($user, ['general' => ['view' => true], 'mcnCraftlink' => ['link' => true]]);
		$this->assertReplyIsError($this->dispatch("craftlink/link/$code/"));
		$this->assertReplyIsError($this->dispatch('craftlink/link/' . str_replace('-', '', $code) . '/'));
	}

	public function test_a_member_linked_to_another_account_appeals_without_linking(): void
	{
		$user = $this->createUserAccount('cl_two', ['email' => 'two@example.com']);
		$this->setVisitorPermissions($user, []);
		$this->linkUser($user, self::JEB, 'jeb_');
		$punishment = $this->storedPunishment(1);
		$service = \XF::service('MinecraftCitiesNetwork\craftlink:Appeals');
		$appeals = \XF::repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
		$this->assertNotNull($appeals->problem($user, $punishment), 'not without the code');

		$code = $this->codes()->exchange($this->issue(), self::HOME);
		$other = $this->codes()->exchange($this->issue('11111111-2222-3333-4444-555555555555', 'Someone'), self::HOME);
		$this->assertNotNull($appeals->problem($user, $punishment, $other), "nor with another player's");
		$this->assertNull($appeals->problem($user, $punishment, $code));
		$appeal = $service->open($user, $punishment, 'Hello', code: $code);
		$this->assertSame($user->user_id, $appeal->user_id);
		$this->assertNull(\XF::em()->findOne('MinecraftCitiesNetwork\craftlink:LinkCode', ['minecraft_uuid' => self::NOTCH]), 'used up');
		$this->assertSame(self::JEB, $this->dbValue('SELECT minecraft_uuid FROM xf_mcn_craftlink_link WHERE user_id = ?', $user->user_id));
	}
}
