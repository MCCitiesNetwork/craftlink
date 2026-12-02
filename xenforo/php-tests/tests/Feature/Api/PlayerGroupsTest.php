<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use Tests\TestCase;
use XF\Entity\User;

/** POST players/groups and the rules for applying mapped forum groups. */
class PlayerGroupsTest extends TestCase
{
	use UsesDatabaseTransactions;

	private User $player;
	private int $vip;
	private int $donor;
	private int $staff;
	private int $unmapped;

	protected function setUp(): void
	{
		parent::setUp();
		$db = \XF::db();
		// Rows only: saving a user group rebuilds permissions, which commits the test's transaction.
		[$this->vip, $this->donor, $this->staff, $this->unmapped] = array_map(function ($title) use ($db)
		{
			$db->insert('xf_user_group', ['title' => $title, 'user_title' => '', 'display_style_priority' => 0,
				'username_css' => '', 'banner_css_class' => '', 'banner_text' => '']);
			return (int) $db->lastInsertId();
		}, ['PT VIP', 'PT Donor', 'PT Staff', 'PT Unmapped']);
		foreach ([['group', 'vip', $this->vip], ['group', 'staff', $this->staff], ['track', 'donor', $this->donor],
			// The primary group: never added as a secondary group.
			['group', 'default', User::GROUP_REG]] AS [$type, $name, $groupId])
		{
			$db->insert('xf_mcn_craftlink_mapping', ['source_type' => $type, 'source_name' => $name, 'user_group_id' => $groupId]);
		}
		$this->player = $this->createUserAccount('pt_player');
		$this->actingAsServer();
	}

	public function test_a_player_who_is_not_linked_is_refused_and_nothing_is_stored(): void
	{
		$this->assertApiError($this->report(['vip']), 404, 'craftlink_not_linked');
		$this->assertDatabaseCount('xf_mcn_craftlink_reported', 0);
	}

	public function test_mapped_groups_are_added_but_never_the_primary_group(): void
	{
		$this->link();

		$this->assertSame(['success' => true], $this->apiBody($this->report(['default', 'vip'])));

		$this->assertSame([$this->vip], $this->secondaryGroups());
		$stored = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_reported WHERE user_id = ?', $this->player->user_id);
		$this->assertSame(['default', 'vip'], json_decode($stored['minecraft_groups']));
		// XenForo drops a primary group from the secondary list itself; sync must not record it as
		// applied either, or a later unlink would take away a group sync never gave.
		$this->assertSame([$this->vip], json_decode($stored['applied_group_ids']));
	}

	public function test_lost_and_hand_added_mapped_groups_are_removed_and_unmapped_ones_stay(): void
	{
		$this->link();
		$this->setSecondaryGroups([$this->vip, $this->staff, $this->unmapped]);

		$this->report(['default']);

		$this->assertSame([$this->unmapped], $this->secondaryGroups());
	}

	public function test_a_track_mapping_applies(): void
	{
		$this->link();

		$this->report(['default'], ['donor']);

		$this->assertSame([$this->donor], $this->secondaryGroups());
	}

	public function test_group_names_match_whatever_their_case(): void
	{
		$this->link();

		$this->report(['VIP']);

		$this->assertSame([$this->vip], $this->secondaryGroups());
	}

	public function test_a_new_name_is_stored_and_no_name_keeps_it(): void
	{
		$this->link();

		$this->report(['vip'], [], 'Notch_2');
		$this->assertDatabaseHas('xf_mcn_craftlink_link', ['user_id' => $this->player->user_id, 'minecraft_name' => 'Notch_2']);

		$this->apiBody($this->api('POST', 'players/groups', ['uuid' => self::NOTCH, 'groups' => ['vip'], 'tracks' => []]));
		$this->assertDatabaseHas('xf_mcn_craftlink_link', ['user_id' => $this->player->user_id, 'minecraft_name' => 'Notch_2']);
	}

	public function test_invalid_reports_are_refused(): void
	{
		$this->link();

		$this->assertApiError($this->api('POST', 'players/groups', ['uuid' => self::NOTCH, 'groups' => 'vip', 'tracks' => []]),
			400, 'craftlink_invalid_groups');
		$this->assertApiError($this->api('POST', 'players/groups', ['uuid' => 'nope', 'groups' => [], 'tracks' => []]),
			400, 'craftlink_invalid_uuid');
		$this->assertApiError($this->api('POST', 'players/groups',
			['uuid' => self::NOTCH, 'name' => 'bad name', 'groups' => [], 'tracks' => []]), 400, 'craftlink_invalid_name');
	}

	public function test_unlinking_removes_every_mapped_group_keeps_the_rest_and_forgets_the_report(): void
	{
		$this->link();
		$this->report(['vip']);
		$this->setSecondaryGroups([$this->vip, $this->unmapped]);

		/** @var Linker $linker */
		$linker = \XF::service('MinecraftCitiesNetwork\craftlink:Linker');
		$linker->unlink($this->freshPlayer());

		$this->assertSame([$this->unmapped], $this->secondaryGroups());
		$this->assertDatabaseMissing('xf_mcn_craftlink_reported', ['user_id' => $this->player->user_id]);
	}

	public function test_a_mapping_change_reapplies_stored_reports_and_removes_groups_sync_gave(): void
	{
		$this->link();
		$this->report(['vip', 'staff']);
		// As the admin page does: through the repository, which also queues the recompute.
		$mappings = \XF::repository('MinecraftCitiesNetwork\craftlink:MappingRepository');
		$mappings->remove('group', 'vip');
		$mappings->replace('group', 'staff', [$this->staff, $this->unmapped]);
		$this->assertDatabaseHas('xf_job', ['unique_key' => 'mcnCraftlinkRecompute']);
		\XF::em()->clearEntityCache('XF:User');

		$this->runJobToCompletion('MinecraftCitiesNetwork\craftlink\Job\RecomputeGroups');

		$expected = [$this->staff, $this->unmapped];
		sort($expected);
		$this->assertSame($expected, $this->secondaryGroups());
	}

	private function link(): void
	{
		$this->linkUser($this->player, self::NOTCH, 'Notch');
	}

	private function report(array $groups, array $tracks = [], string $name = 'Notch')
	{
		return $this->api('POST', 'players/groups', ['uuid' => self::NOTCH, 'name' => $name, 'groups' => $groups, 'tracks' => $tracks]);
	}

	private function freshPlayer(): User
	{
		\XF::em()->clearEntityCache('XF:User');
		return \XF::em()->find('XF:User', $this->player->user_id);
	}

	private function secondaryGroups(): array
	{
		$ids = array_map('intval', array_filter(explode(',', (string) $this->dbValue(
			'SELECT secondary_group_ids FROM xf_user WHERE user_id = ?', $this->player->user_id))));
		sort($ids);
		return $ids;
	}

	private function setSecondaryGroups(array $ids): void
	{
		\XF::db()->update('xf_user', ['secondary_group_ids' => implode(',', $ids)], 'user_id = ?', $this->player->user_id);
		\XF::em()->clearEntityCache('XF:User');
	}
}
