<?php

namespace Tests\Feature;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use MinecraftCitiesNetwork\craftlink\Repository\VoteRepository;
use Tests\TestCase;
use XF\Entity\User;

/** What members see of votes: today's check marks, ranks, and the criteria for groups and trophies. */
class VoteTest extends TestCase
{
	use UsesDatabaseTransactions;

	private int $next = 1;

	protected function setUp(): void
	{
		parent::setUp();
		\XF::options()->guestTimeZone = 'UTC';
	}

	private function repo(): VoteRepository
	{
		return \XF::repository('MinecraftCitiesNetwork\craftlink:VoteRepository');
	}

	private function votes(string $uuid, int $count = 1, array $changes = []): void
	{
		for ($i = 0; $i < $count; $i++)
		{
			$n = $this->next++;
			$this->assertNull($this->repo()->record($changes + ['id' => sprintf('00000000-0000-4000-8000-%012d', $n),
				'uuid' => $uuid, 'name' => 'P' . substr($uuid, 0, 4), 'site' => "Site $n", 'voted_at' => \XF::$time]));
		}
	}

	private static function player(int $n): string
	{
		return sprintf('%08d-0000-4000-8000-000000000000', $n);
	}

	private function member(string $timezone = 'UTC', string $uuid = self::NOTCH): User
	{
		$user = $this->createUserAccount();
		$user->setTrusted('timezone', $timezone);
		$this->linkUser($user, $uuid, $uuid === self::NOTCH ? 'Notch' : 'jeb_');
		return $user;
	}

	public function test_a_site_voted_on_today_has_a_check_mark_whatever_its_capitals(): void
	{
		$user = $this->member();
		$this->votes(self::NOTCH, 1, ['site' => 'PlanetMinecraft.com']);
		$this->votes(self::JEB, 1, ['site' => 'TopG']);
		$this->assertTrue($user->hasVotedOnCraftLink(' planetminecraft.COM '));
		$this->assertFalse($user->hasVotedOnCraftLink('TopG'), "another player's vote");
		$this->assertFalse($user->hasVotedOnCraftLink(''));
	}

	public function test_today_starts_at_midnight_where_the_member_is(): void
	{
		$now = \XF::$time;
		// 00:30 on 2 November in Singapore, 16:30 on the 1st in UTC. The vote was an hour before.
		\XF::$time = gmmktime(16, 30, 0, 11, 1, 2026);
		try
		{
			$this->votes(self::NOTCH, 1, ['site' => 'MineRank', 'voted_at' => \XF::$time - 3600]);
			$this->votes(self::JEB, 1, ['site' => 'MineRank', 'voted_at' => \XF::$time - 3600]);
			$this->assertFalse($this->member('Asia/Singapore')->hasVotedOnCraftLink('MineRank'));
			$this->assertTrue($this->member('Europe/London', self::JEB)->hasVotedOnCraftLink('MineRank'));
		}
		finally
		{
			\XF::$time = $now;
		}
	}

	public function test_guests_and_unlinked_members_have_no_check_marks(): void
	{
		$this->votes(self::NOTCH, 1, ['site' => 'MineRank']);
		$this->assertFalse(\XF::repository('XF:User')->getGuestUser()->hasVotedOnCraftLink('MineRank'));
		$this->assertFalse($this->createUserAccount()->hasVotedOnCraftLink('MineRank'));
	}

	public function test_many_sites_take_one_query(): void
	{
		$user = $this->member();
		$user->CraftLink;
		$db = \XF::db();
		$before = $db->getQueryCount();
		foreach (range(1, 12) AS $n)
		{
			$user->hasVotedOnCraftLink("Site $n");
		}
		$this->assertSame(1, $db->getQueryCount() - $before);
	}

	public function test_players_with_the_same_count_share_a_rank_across_pages(): void
	{
		foreach ([1 => 3, 2 => 2, 3 => 2, 4 => 2, 5 => 1] AS $n => $count)
		{
			$this->votes(self::player($n), $count);
		}
		$ranks = fn(int $page, int $perPage) => array_column($this->repo()->topVoters('month', $page, $perPage), 'rank');
		$this->assertSame([1, 2, 2, 2, 5], $ranks(1, 10));
		$this->assertSame([2, 5], $ranks(2, 3));
		$this->assertSame(5, $this->repo()->countVoters('month'));
		$this->assertSame(['rank' => 5, 'votes' => 1], $this->repo()->standing('month', self::player(5)));
		$this->assertNull($this->repo()->standing('month', self::player(9)));
	}

	public function test_each_period_counts_its_own_votes(): void
	{
		$now = \XF::$time;
		\XF::$time = gmmktime(12, 0, 0, 1, 15, 2027);
		try
		{
			$this->votes(self::NOTCH, 1);
			$this->votes(self::NOTCH, 2, ['voted_at' => gmmktime(12, 0, 0, 12, 20, 2026)]);
			$this->votes(self::NOTCH, 4, ['voted_at' => gmmktime(12, 0, 0, 11, 20, 2026)]);
			$votes = fn(string $period) => array_column($this->repo()->topVoters($period, 1, 10), 'votes');
			$this->assertSame([[1], [2], [7]], [$votes('month'), $votes('last_month'), $votes('all')]);
		}
		finally
		{
			\XF::$time = $now;
		}
	}

	public function test_a_linked_voter_shows_with_their_member(): void
	{
		$user = $this->member();
		$this->votes(self::NOTCH);
		$this->votes(self::JEB);
		$voters = array_column($this->repo()->topVoters('all', 1, 10), null, 'uuid');
		$this->assertSame([$user->user_id, 'Notch'], [$voters[self::NOTCH]['user']->user_id, $voters[self::NOTCH]['name']]);
		$this->assertNull($voters[self::JEB]['user']);
	}

	public function test_deleting_a_member_keeps_the_votes(): void
	{
		$user = $this->member();
		$this->votes(self::NOTCH, 2);
		$user->delete();
		$this->assertSame(2, $this->repo()->topVoters('all', 1, 10)[0]['votes']);
	}

	public function test_criteria_count_votes(): void
	{
		$user = $this->member();
		$this->votes(self::NOTCH, 3);
		$this->votes(self::NOTCH, 2, ['voted_at' => \XF::$time - 40 * 86400]);
		$matches = fn(string $rule, int $votes, User $who) => \XF::app()->criteria('XF:User',
			[$rule => ['rule' => $rule, 'data' => ['votes' => $votes]]])->isMatched($who);
		$this->assertSame([true, false], [$matches('mcn_craftlink_votes_recent', 3, $user), $matches('mcn_craftlink_votes_recent', 4, $user)]);
		$this->assertSame([true, false], [$matches('mcn_craftlink_votes_total', 5, $user), $matches('mcn_craftlink_votes_total', 6, $user)]);
		$this->assertFalse($matches('mcn_craftlink_votes_total', 0, $this->createUserAccount()), 'someone who has not linked never matches');
	}

	public function test_reset_forgets_everything(): void
	{
		$this->votes(self::NOTCH, 2);
		$this->assertTrue($this->repo()->hasVotes());
		$this->assertCount(2, $this->repo()->sitesSeen());
		$this->repo()->reset();
		$this->assertSame([[], 0, false], [$this->repo()->sitesSeen(), $this->repo()->countVoters('all'), $this->repo()->hasVotes()]);
	}
}
