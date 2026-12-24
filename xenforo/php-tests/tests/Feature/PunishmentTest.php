<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use PHPUnit\Framework\Attributes\DataProvider;
use Tests\TestCase;

/** What a punishment's state and length are shown as, and that punishments outlive the member. */
class PunishmentTest extends TestCase
{
	use UsesDatabaseTransactions;

	/** Dates are offsets from now, except an end of 0, which is permanent. */
	public static function states(): array
	{
		return [
			'kick' => [['punishment_type' => 'kick'], '', ''],
			'permanent' => [[], 'active', 'Permanent'],
			'running' => [['start_date' => -86400, 'end_date' => 6 * 86400], 'active', '7 days'],
			'ran out' => [['start_date' => -7200, 'end_date' => -3600], 'expired', '1 hour'],
			'lifted before its end' => [['start_date' => -60, 'end_date' => 3540, 'is_lifted' => 1], 'lifted', '1 hour'],
			'lifted, and its end has passed since' => [['start_date' => -7200, 'end_date' => -3600, 'is_lifted' => 1], 'lifted', '1 hour'],
			'a day and a half' => [['end_date' => 36 * 3600], 'active', '36 hours'],
			'seconds short of a week' => [['end_date' => 7 * 86400 - 2], 'active', '7 days'],
			'an odd length' => [['end_date' => 3 * 86400 + 4000], 'active', '3 days'],
			'seconds' => [['end_date' => 5], 'active', '1 minute'],
		];
	}

	#[DataProvider('states')]
	public function test_the_state_and_length(array $values, string $state, string $length): void
	{
		$values += ['punishment_type' => 'ban', 'start_date' => 0, 'end_date' => 0];
		$values['start_date'] += \XF::$time;
		if ($values['end_date'])
		{
			$values['end_date'] += \XF::$time;
		}
		/** @var Punishment $punishment */
		$punishment = \XF::em()->create('MinecraftCitiesNetwork\craftlink:Punishment');
		$punishment->bulkSet($values);

		$this->assertSame([$state, $length], [$punishment->getState(), (string) $punishment->getLength()]);
	}

	public function test_deleting_a_member_keeps_their_punishments(): void
	{
		$user = $this->createUserAccount('pt_temp');
		$this->linkUser($user, self::NOTCH, 'Notch');
		$this->actingAsServer();
		$this->apiBody($this->api('POST', 'punishments/batch',
			['source' => 'libertybans', 'instance_id' => self::INSTANCE, 'punishments' => [self::punishment(1)]]));

		\XF::em()->clearEntityCache('XF:User');
		\XF::em()->find('XF:User', $user->user_id)->delete();

		$this->assertDatabaseHas('xf_mcn_craftlink_punishment', ['source_id' => 1, 'minecraft_uuid' => self::NOTCH]);
	}
}
