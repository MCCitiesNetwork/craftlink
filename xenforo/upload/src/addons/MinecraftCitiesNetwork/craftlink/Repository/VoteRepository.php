<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftHead;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use XF\Db\AbstractAdapter;
use XF\Mvc\Entity\Repository;

/** Votes from vote sites. They belong to the Minecraft account, so they outlive a forum account. */
class VoteRepository extends Repository
{
	/** Each vote, kept for KEPT_SECONDS */
	public const TABLE = 'xf_mcn_craftlink_vote';
	/** A player's votes in one month, such as 202612 */
	public const TOTAL_TABLE = 'xf_mcn_craftlink_vote_total';
	/** A player's name and votes altogether */
	public const VOTER_TABLE = 'xf_mcn_craftlink_voter';

	public const PERIODS = ['month', 'last_month', 'all'];
	public const RECENT_SECONDS = 30 * 86400;
	public const KEPT_SECONDS = 60 * 86400;

	protected const MAX_SITE = 100;
	/** Sites take one vote in 12 to 24 hours, so a second one sooner is the same vote sent to two servers. */
	protected const SAME_VOTE_SECONDS = 3600;

	/** Counts a vote as the API sends it. Returns null when done with it, else why it was refused. */
	public function record(array $vote): ?string
	{
		$uuid = is_string($vote['uuid'] ?? null) ? MinecraftId::uuid($vote['uuid']) : null;
		if ($uuid === null)
		{
			return 'craftlink_invalid_uuid';
		}
		$id = is_string($vote['id'] ?? null) ? MinecraftId::uuid($vote['id']) : null;
		$name = is_string($vote['name'] ?? null) ? MinecraftId::name($vote['name']) : null;
		$site = is_string($vote['site'] ?? null) ? trim($vote['site']) : '';
		$date = $vote['voted_at'] ?? null;
		if ($id === null || $name === null || $site === '' || !mb_check_encoding($site, 'UTF-8') || mb_strlen($site) > self::MAX_SITE || !is_int($date) || $date < 1)
		{
			return 'craftlink_invalid_vote';
		}

		$newVoter = $this->db()->executeTransaction(fn(AbstractAdapter $db) => $this->count($db, $id, $uuid, $name, $site, min($date, \XF::$time)),
			AbstractAdapter::ALLOW_DEADLOCK_RERUN);
		// The cache was read when the request began. A lone voter means that every vote was deleted since.
		if (!$this->hasVotes() || ($newVoter && $this->countVoters('all') === 1))
		{
			$this->cache()->setValue('hasVotes', true);
		}
		return null;
	}

	/** Returns whether this is the player's first vote. */
	protected function count(AbstractAdapter $db, string $id, string $uuid, string $name, string $site, int $date): bool
	{
		// Also locks the player's row, so one vote sent to two servers can't be counted by both at once.
		$newVoter = $db->query('INSERT INTO ' . self::VOTER_TABLE . ' (minecraft_uuid, minecraft_name) VALUES (?, ?)
			ON DUPLICATE KEY UPDATE minecraft_name = VALUES(minecraft_name)', [$uuid, $name])->rowsAffected() === 1;
		$sites = $db->fetchAllColumn('SELECT site FROM ' . self::TABLE . ' WHERE minecraft_uuid = ? AND vote_date > ? AND vote_date < ?',
			[$uuid, $date - self::SAME_VOTE_SECONDS, $date + self::SAME_VOTE_SECONDS]);
		$counted = in_array($this->foldSite($site), array_map([$this, 'foldSite'], $sites), true)
			|| $db->fetchOne('SELECT 1 FROM ' . self::TABLE . ' WHERE vote_id = ?', $id);
		if ($counted)
		{
			return $newVoter;
		}

		$db->insert(self::TABLE, ['vote_id' => $id, 'minecraft_uuid' => $uuid, 'site' => $site, 'vote_date' => $date]);
		$db->query('INSERT INTO ' . self::TOTAL_TABLE . ' (minecraft_uuid, vote_month, vote_count) VALUES (?, ?, 1)
			ON DUPLICATE KEY UPDATE vote_count = vote_count + 1', [$uuid, $this->month($date)]);
		$db->query('UPDATE ' . self::VOTER_TABLE . ' SET vote_count = vote_count + 1, recent_count = recent_count + ? WHERE minecraft_uuid = ?',
			[$date > \XF::$time - self::RECENT_SECONDS ? 1 : 0, $uuid]);
		return $newVoter;
	}

	/** Deletes old votes, which the totals no longer need, and counts the last 30 days again. */
	public function cleanUp(): void
	{
		$db = $this->db();
		$db->delete(self::TABLE, 'vote_date < ?', \XF::$time - self::KEPT_SECONDS);
		$db->query('UPDATE ' . self::VOTER_TABLE . ' AS voter SET recent_count = (
			SELECT COUNT(*) FROM ' . self::TABLE . ' AS vote WHERE vote.minecraft_uuid = voter.minecraft_uuid AND vote.vote_date > ?
		) WHERE recent_count > 0', \XF::$time - self::RECENT_SECONDS);
	}

	/** The sites the player has voted on since midnight in the time zone, in lower case. */
	public function sitesVotedToday(string $uuid, string $timeZone): array
	{
		$midnight = (new \DateTime('@' . \XF::$time))->setTimezone($this->zone($timeZone))->setTime(0, 0)->getTimestamp();
		return array_map([$this, 'foldSite'], $this->db()->fetchAllColumn('SELECT DISTINCT site FROM ' . self::TABLE . '
			WHERE minecraft_uuid = ? AND vote_date >= ?', [$uuid, $midnight]));
	}

	/** A site's name with capitals and outer spaces left out, for comparing. */
	public function foldSite(string $site): string
	{
		return mb_strtolower(trim($site));
	}

	/** Whether any vote was ever counted. From the cache that every page loads, so it costs nothing. */
	public function hasVotes(): bool
	{
		return (bool) $this->cache()->getValue('hasVotes');
	}

	/**
	 * One page of the players with the most votes in the period.
	 *
	 * @return array[] rank, uuid, name, votes, user (null when not linked) and head, an image address
	 */
	public function topVoters(string $period, int $page, int $perPage, int $headSize = 32): array
	{
		[$table, $where, $params] = $this->source($period);
		$db = $this->db();
		$rows = $db->fetchAll($db->limit("SELECT minecraft_uuid, vote_count FROM $table WHERE $where ORDER BY vote_count DESC, minecraft_uuid DESC",
			$perPage, ($page - 1) * $perPage), $params);
		if (!$rows)
		{
			return [];
		}

		$uuids = array_column($rows, 'minecraft_uuid');
		$names = $db->fetchPairs('SELECT minecraft_uuid, minecraft_name FROM ' . self::VOTER_TABLE . ' WHERE minecraft_uuid IN (' . $db->quote($uuids) . ')');
		$links = [];
		foreach ($this->finder('MinecraftCitiesNetwork\craftlink:Link')->where('minecraft_uuid', $uuids)->with('User')->fetch() AS $link)
		{
			$links[$link->minecraft_uuid] = $link;
		}

		$voters = [];
		$rank = 0;
		$previous = null;
		foreach ($rows AS $i => $row)
		{
			if ($row['vote_count'] !== $previous)
			{
				// Only the first row's rank depends on earlier pages.
				$rank = $previous === null ? $this->rank($period, (int) $row['vote_count']) : ($page - 1) * $perPage + $i + 1;
				$previous = $row['vote_count'];
			}
			/** @var Link|null $link */
			$link = $links[$row['minecraft_uuid']] ?? null;
			$voters[] = [
				'rank' => $rank,
				'uuid' => $row['minecraft_uuid'],
				'name' => $link && $link->minecraft_name !== '' ? $link->minecraft_name : ($names[$row['minecraft_uuid']] ?? ''),
				'votes' => (int) $row['vote_count'],
				'user' => $link ? $link->User : null,
				'head' => MinecraftHead::url($row['minecraft_uuid'], $headSize),
			];
		}
		return $voters;
	}

	public function countVoters(string $period): int
	{
		[$table, $where, $params] = $this->source($period);
		return (int) $this->db()->fetchOne("SELECT COUNT(*) FROM $table WHERE $where", $params);
	}

	/** The player's rank and votes in the period, or null when they have none. */
	public function standing(string $period, string $uuid): ?array
	{
		$votes = $this->votesIn($period, $uuid);
		return $votes ? ['rank' => $this->rank($period, $votes), 'votes' => $votes] : null;
	}

	public function votesIn(string $period, string $uuid): int
	{
		[$table, $where, $params] = $this->source($period);
		return (int) $this->db()->fetchOne("SELECT vote_count FROM $table WHERE $where AND minecraft_uuid = ?", array_merge($params, [$uuid]));
	}

	/** Every site a vote came from in the last 60 days: site, votes and last_vote, the latest first. */
	public function sitesSeen(): array
	{
		return $this->db()->fetchAll('SELECT site, COUNT(*) AS votes, MAX(vote_date) AS last_vote FROM ' . self::TABLE . ' GROUP BY site ORDER BY last_vote DESC, site');
	}

	/** Deletes every vote and total. */
	public function reset(): void
	{
		$this->db()->executeTransaction(function (AbstractAdapter $db)
		{
			// Voters first, as when a vote is counted, so the two wait for each other.
			foreach ([self::VOTER_TABLE, self::TABLE, self::TOTAL_TABLE] AS $table)
			{
				$db->delete($table, '1=1');
			}
		}, AbstractAdapter::ALLOW_DEADLOCK_RERUN);
		$this->cache()->setValue('hasVotes', false);
	}

	/** One more than the number of players with more votes, so equal counts share a rank. */
	protected function rank(string $period, int $votes): int
	{
		[$table, $where, $params] = $this->source($period);
		return 1 + (int) $this->db()->fetchOne("SELECT COUNT(*) FROM $table WHERE $where AND vote_count > ?", array_merge($params, [$votes]));
	}

	/** The table, condition and its values for a period. */
	protected function source(string $period): array
	{
		if ($period === 'all')
		{
			return [self::VOTER_TABLE, 'vote_count > 0', []];
		}
		$month = $this->month(\XF::$time);
		if ($period === 'last_month')
		{
			$month = $month % 100 === 1 ? $month - 89 : $month - 1;
		}
		return [self::TOTAL_TABLE, 'vote_month = ?', [$month]];
	}

	/** The month in the forum's own time zone, such as 202612. */
	protected function month(int $date): int
	{
		return (int) (new \DateTime('@' . $date))->setTimezone($this->zone((string) $this->options()->guestTimeZone))->format('Ym');
	}

	/** UTC for a name PHP doesn't know, which an old or imported account may have. */
	protected function zone(string $name): \DateTimeZone
	{
		try
		{
			return new \DateTimeZone($name);
		}
		catch (\Exception $e)
		{
			return new \DateTimeZone('UTC');
		}
	}

	protected function cache(): \XF\SimpleCacheSet
	{
		return $this->app()->simpleCache()->getSet('MinecraftCitiesNetwork/craftlink');
	}
}
