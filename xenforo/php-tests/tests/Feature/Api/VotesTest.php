<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** POST votes/batch: which votes count, once each. */
class VotesTest extends TestCase
{
	use UsesDatabaseTransactions;

	protected function setUp(): void
	{
		parent::setUp();
		$this->actingAsServer();
		\XF::options()->guestTimeZone = 'Asia/Singapore';
	}

	private static function id(int $n): string
	{
		return sprintf('00000000-0000-4000-8000-%012d', $n);
	}

	private static function vote(int $n, array $changes = []): array
	{
		return $changes + ['id' => self::id($n), 'uuid' => self::NOTCH, 'name' => 'Notch', 'site' => 'MineRank', 'voted_at' => \XF::$time - 7200];
	}

	private function codes(array ...$votes): array
	{
		return array_column($this->apiBody($this->api('POST', 'votes/batch', ['votes' => $votes]))['results'], 'code');
	}

	private function voter(string $uuid = self::NOTCH): array
	{
		return \XF::db()->fetchRow('SELECT minecraft_name, vote_count, recent_count FROM xf_mcn_craftlink_voter WHERE minecraft_uuid = ?', $uuid) ?: [];
	}

	private function total(string $uuid = self::NOTCH): int
	{
		return (int) ($this->voter($uuid)['vote_count'] ?? 0);
	}

	private function months(): array
	{
		return array_map('intval', \XF::db()->fetchPairs('SELECT vote_month, vote_count FROM xf_mcn_craftlink_vote_total WHERE minecraft_uuid = ? ORDER BY vote_month', self::NOTCH));
	}

	public function test_the_contract_sample_is_counted(): void
	{
		$sample = json_decode(file_get_contents(dirname(__DIR__, 5) . '/contract/v1/votes-batch.request.json'), true);
		$body = $this->apiBody($this->api('POST', 'votes/batch', $sample));
		$this->assertSame([null, null], array_column($body['results'], 'code'));
		$this->assertSame(array_column($sample['votes'], 'id'), array_column($body['results'], 'id'));
		$this->assertSame(1, $this->total());
	}

	public function test_the_handshake_offers_votes(): void
	{
		$this->assertContains('votes', $this->apiBody($this->api('GET', 'handshake'))['features']);
	}

	public function test_the_same_vote_sent_twice_counts_once(): void
	{
		$this->assertSame([null, null], $this->codes(self::vote(1), self::vote(1)));
		$this->assertSame([null], $this->codes(self::vote(1)));
		$this->assertSame(1, $this->total());
	}

	public function test_one_vote_that_reaches_two_servers_counts_once(): void
	{
		$this->codes(self::vote(1));
		$this->actingAsServer(900002, 'Test server B');
		$this->assertSame([null], $this->codes(self::vote(2, ['voted_at' => \XF::$time - 7200 + 3, 'site' => 'minerank'])));
		$this->assertSame(1, $this->total());
	}

	public function test_votes_on_other_sites_by_others_or_an_hour_apart_all_count(): void
	{
		$this->codes(self::vote(1), self::vote(2, ['site' => 'TopG']), self::vote(3, ['voted_at' => \XF::$time - 7200 + 3600]),
			self::vote(4, ['uuid' => self::JEB, 'name' => 'jeb_']));
		$this->assertSame([3, 1], [$this->total(), $this->total(self::JEB)]);
	}

	public function test_what_is_wrong_is_refused_and_the_rest_counts(): void
	{
		$bad = [
			['uuid' => 'x'], ['uuid' => null], ['name' => 'not a name'], ['name' => 5], ['site' => ''], ['site' => '   '],
			['site' => str_repeat('a', 101)], ['site' => null], ['voted_at' => 0], ['voted_at' => '5'], ['id' => 'x'], ['id' => 7],
		];
		$votes = array_map(fn($changes, $n) => self::vote($n + 10, $changes), $bad, array_keys($bad));
		$votes[] = self::vote(1);
		$invalid = 'craftlink_invalid_vote';
		$this->assertSame(['craftlink_invalid_uuid', 'craftlink_invalid_uuid', $invalid, $invalid, $invalid, $invalid, $invalid, $invalid, $invalid, $invalid, $invalid, $invalid, null],
			$this->codes(...$votes));
		$this->assertSame(1, $this->total());
	}

	public function test_a_malformed_batch_is_refused(): void
	{
		foreach ([[], ['votes' => []], ['votes' => 'x'], ['votes' => ['a' => self::vote(1)]], ['votes' => ['x']],
			['votes' => array_map(fn($n) => self::vote($n), range(1, 51))]] AS $body)
		{
			$this->assertApiError($this->api('POST', 'votes/batch', $body), 400, 'craftlink_invalid_batch');
		}
	}

	public function test_a_time_in_the_future_counts_as_now(): void
	{
		$this->codes(self::vote(1, ['voted_at' => \XF::$time + 90000000]));
		$this->assertSame(\XF::$time, (int) $this->dbValue('SELECT vote_date FROM xf_mcn_craftlink_vote'));
	}

	public function test_a_site_name_with_an_emoji_is_kept(): void
	{
		$this->codes(self::vote(1, ['site' => str_repeat('🔥', 100)]));
		$this->assertSame(1, $this->total());
	}

	public function test_months_follow_the_forums_time_zone(): void
	{
		// 23:30 on 31 October and 00:30 on 1 November in Singapore: both are 31 October in UTC.
		$this->codes(self::vote(1, ['voted_at' => gmmktime(15, 30, 0, 10, 31, 2026)]), self::vote(2, ['voted_at' => gmmktime(16, 30, 0, 10, 31, 2026)]));
		$this->assertSame([202610 => 1, 202611 => 1], $this->months());
	}

	public function test_the_newest_name_is_shown(): void
	{
		$this->codes(self::vote(1), self::vote(2, ['name' => 'Notch2', 'site' => 'TopG']));
		$this->assertSame('Notch2', $this->voter()['minecraft_name']);
	}

	public function test_clean_up_keeps_totals_and_recounts_the_last_30_days(): void
	{
		$day = 86400;
		$this->codes(self::vote(1, ['voted_at' => \XF::$time - 61 * $day]), self::vote(2, ['voted_at' => \XF::$time - 29 * $day]),
			self::vote(3, ['voted_at' => \XF::$time - 31 * $day]));
		$this->assertSame(['Notch', 3, 1], [$this->voter()['minecraft_name'], $this->total(), (int) $this->voter()['recent_count']]);
		\XF::$time += 2 * $day;
		try
		{
			\MinecraftCitiesNetwork\craftlink\Cron\CleanUp::run();
		}
		finally
		{
			\XF::$time -= 2 * $day;
		}
		$this->assertSame([3, 0], [$this->total(), (int) $this->voter()['recent_count']]);
		$this->assertSame(2, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_vote'));
		$this->assertSame(3, array_sum($this->months()));
	}

	public function test_only_a_game_server_may_send_votes(): void
	{
		$this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false, 'scopes' => ['craftlink:appeals'], 'title' => 'Bot']);
		$this->assertSame(403, $this->api('POST', 'votes/batch', ['votes' => [self::vote(1)]])->getResponseCode());
		$this->assertSame(0, $this->total());
	}
}
