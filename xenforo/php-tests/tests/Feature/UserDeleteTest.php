<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** Deleting a linked forum user frees their Minecraft account and tells the game servers. */
class UserDeleteTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const UUID = 'bbbbbbbb-0000-4000-8000-000000000001';

	public function test_deleting_a_linked_user_frees_the_account_and_queues_an_unlinked_job(): void
	{
		$user = $this->createUserAccount('pt_temp');
		$this->linkUser($user, self::UUID, 'Temp');
		$userId = $user->user_id;

		\XF::em()->clearEntityCache('XF:User');
		\XF::em()->find('XF:User', $userId)->delete();

		$this->assertDatabaseMissing('xf_mcn_craftlink_link', ['minecraft_uuid' => self::UUID]);
		$job = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_job');
		$this->assertSame(['unlinked', 0, self::UUID], [$job['job_type'], (int) $job['target_api_key_id'], $job['minecraft_uuid']]);
		$this->assertSame(['forum_user_id' => $userId, 'forum_username' => 'pt_temp'], json_decode($job['payload'], true));

		$this->actingAsServer();
		$this->apiBody($this->api('POST', 'link-codes', ['uuid' => self::UUID, 'name' => 'Temp']));
	}
}
