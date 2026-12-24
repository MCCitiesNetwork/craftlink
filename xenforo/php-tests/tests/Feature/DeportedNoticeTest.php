<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use Tests\TestCase;

/** Which linked members are shown as deported, until when, and to whom. */
class DeportedNoticeTest extends TestCase
{
	use UsesDatabaseTransactions;

	private int $userId;

	protected function setUp(): void
	{
		parent::setUp();
		$user = $this->createUserAccount('pt_deported');
		$this->userId = $user->user_id;
		$this->linkUser($user, self::NOTCH, 'Notch');
		$this->actingAsMember([], ['general' => ['view' => true], 'mcnCraftlink' => ['viewDeportedNotice' => true]]);
	}

	private function add(array $values): void
	{
		static $id = 0;
		\XF::db()->insert(PunishmentRepository::TABLE, $values + ['source' => 'libertybans', 'source_id' => ++$id,
			'punishment_type' => 'deportation', 'minecraft_uuid' => self::NOTCH, 'reason' => '', 'start_date' => 1]);
	}

	private function until(): ?int
	{
		return \XF::em()->find('MinecraftCitiesNetwork\craftlink:Link', $this->userId)->getDeportedUntil();
	}

	public function test_a_current_deportation_counts_and_an_expired_one_does_not(): void
	{
		$this->add(['end_date' => \XF::$time - 10]);
		$this->add(['end_date' => \XF::$time + 500]);
		$this->assertSame(\XF::$time + 500, $this->until());
	}

	public function test_of_two_the_one_without_an_end_counts(): void
	{
		$this->add(['end_date' => \XF::$time + 500]);
		$this->add(['end_date' => 0]);
		$this->assertSame(0, $this->until());
	}

	public function test_lifted_and_expired_deportations_and_mutes_do_not_count(): void
	{
		$this->add(['end_date' => 0, 'is_lifted' => 1]);
		$this->add(['end_date' => \XF::$time - 10]);
		$this->add(['end_date' => 0, 'punishment_type' => 'mute']);
		$this->assertNull($this->until());
	}

	public function test_it_takes_the_permission(): void
	{
		$this->add(['end_date' => 0]);
		$this->actingAsMember([], ['general' => ['view' => true]]);
		$this->assertNull($this->until());
	}

	public function test_a_player_who_is_not_linked_is_left_out(): void
	{
		$this->add(['end_date' => 0, 'minecraft_uuid' => self::JEB]);
		/** @var PunishmentRepository $punishments */
		$punishments = \XF::repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		$this->assertSame([], $punishments->deportedPlayers());
	}
}
