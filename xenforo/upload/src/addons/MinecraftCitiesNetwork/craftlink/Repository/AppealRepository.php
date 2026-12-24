<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use XF\Entity\User;
use XF\Mvc\Entity\Finder;
use XF\Mvc\Entity\Repository;
use XF\Phrase;

/** Appeals, and the rules for who may open one and when. */
class AppealRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_appeal';
	public const VOTE_TABLE = 'xf_mcn_craftlink_appeal_vote';
	public const STATES = ['open', 'accepted', 'denied'];

	/**
	 * Why this member can't appeal this punishment now, or null when they can. Never checks forum
	 * permissions, because an account waiting for confirmation has only a guest's.
	 *
	 * @param LinkCode|null $code one from a ban screen, for a member linked to another Minecraft account
	 */
	public function problem(User $user, Punishment $punishment, ?LinkCode $code = null): ?Phrase
	{
		if (!$this->options()->mcnCraftlinkAppeals)
		{
			return \XF::phrase('mcn_craftlink_appeals_off');
		}
		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		if (!$user->user_id || !$actions->isOwn($user, $punishment) && !($code && $code->allowsAppealOf($punishment)))
		{
			return \XF::phrase('mcn_craftlink_appeal_not_yours');
		}
		if (!$punishment->punishment_id || $punishment->getState() !== 'active')
		{
			return \XF::phrase('mcn_craftlink_action_not_active');
		}
		if ($this->openFor($punishment->source, $punishment->source_id))
		{
			return \XF::phrase('mcn_craftlink_appeal_already_open');
		}
		$next = $this->nextDate($punishment->source, $punishment->source_id);
		return $next ? \XF::phrase('mcn_craftlink_appeal_again_from', ['date' => \XF::language()->dateTime($next)]) : null;
	}

	/** When the punishment can be appealed again after a decision, by whichever account, or 0 when it can be now. */
	public function nextDate(string $source, int $sourceId): int
	{
		$decided = (int) $this->db()->fetchOne('SELECT MAX(decide_date) FROM ' . self::TABLE . " WHERE source = ? AND source_id = ? AND state <> 'open'",
			[$source, $sourceId]);
		$next = $decided + $this->options()->mcnCraftlinkAppealCooldown * 86400;
		return $decided && $next > \XF::$time ? $next : 0;
	}

	public function openFor(string $source, int $sourceId): ?Appeal
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:Appeal')
			->where(['source' => $source, 'source_id' => $sourceId, 'state' => 'open'])
			->fetchOne();
	}

	/** The member's own, newest first. */
	public function findForUser(User $user): Finder
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:Appeal')
			->with('Punishment')
			->where('user_id', $user->user_id)
			->order('appeal_id', 'DESC');
	}

	/** Whether they may act on it as staff. Nobody handles an appeal of their own, or about their own Minecraft account. */
	public function isHandler(User $user, Appeal $appeal): bool
	{
		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		return $user->canHandleCraftLinkAppeals() && $user->user_id !== $appeal->user_id
			&& !$actions->isOwn($user, $appeal->getShownPunishment());
	}

	/**
	 * Open ones whose punishment still applies, those waiting for staff first and then the oldest, or
	 * decided ones, the latest first.
	 */
	public function findForStaff(string $state): Finder
	{
		$finder = $this->finder('MinecraftCitiesNetwork\craftlink:Appeal')->where('state', $state);
		if ($state !== 'open')
		{
			return $finder->with('Punishment')->order([['decide_date', 'DESC'], ['appeal_id', 'DESC']]);
		}
		return $finder->with('Punishment', true)
			->with('Punishment.PendingAction')
			->where('Punishment.is_lifted', 0)
			->whereOr(['Punishment.end_date', '=', 0], ['Punishment.end_date', '>', \XF::$time])
			->order([['awaiting_staff', 'DESC'], ['last_message_date', 'ASC'], ['appeal_id', 'ASC']]);
	}

	/** The appeals of the same punishment before this one, newest first. */
	public function findEarlier(Appeal $appeal): Finder
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:Appeal')
			->with('Punishment')
			->where(['source' => $appeal->source, 'source_id' => $appeal->source_id])
			->where('appeal_id', '<', $appeal->appeal_id)
			->order('appeal_id', 'DESC');
	}

	public function findMessages(Appeal $appeal): Finder
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:AppealMessage')
			->with('User')
			->where('appeal_id', $appeal->appeal_id)
			->order('message_id');
	}

	/** Staff votes on it, in the order they came. Never for the player. */
	public function findVotes(Appeal $appeal): Finder
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:AppealVote')
			->with('User')
			->where('appeal_id', $appeal->appeal_id)
			->order('vote_id');
	}

	/**
	 * How staff voted on several appeals. One nobody voted on is left out.
	 *
	 * @param int[] $appealIds
	 * @return array<int, array{for: int, against: int}> by appeal
	 */
	public function countVotes(array $appealIds): array
	{
		$counts = [];
		if ($appealIds)
		{
			$rows = $this->db()->fetchAll('SELECT appeal_id, SUM(is_for = 1) AS votes_for, SUM(is_for = 0) AS votes_against FROM '
				. self::VOTE_TABLE . ' WHERE appeal_id IN (' . $this->db()->quote($appealIds) . ') GROUP BY appeal_id');
			foreach ($rows AS $row)
			{
				$counts[$row['appeal_id']] = ['for' => (int) $row['votes_for'], 'against' => (int) $row['votes_against']];
			}
		}
		return $counts;
	}

	/**
	 * How one member voted on several appeals. One they didn't vote on is left out.
	 *
	 * @param int[] $appealIds
	 * @return array<int, int> 1 for, 0 against, by appeal
	 */
	public function votesOf(User $user, array $appealIds): array
	{
		return $appealIds && $user->user_id ? $this->db()->fetchPairs('SELECT appeal_id, is_for FROM ' . self::VOTE_TABLE
			. ' WHERE user_id = ? AND appeal_id IN (' . $this->db()->quote($appealIds) . ')', $user->user_id) : [];
	}

	/**
	 * @param int[] $appealIds
	 * @return array<int, int> by appeal
	 */
	public function countMessages(array $appealIds): array
	{
		return $appealIds ? $this->db()->fetchPairs('SELECT appeal_id, COUNT(*) FROM xf_mcn_craftlink_appeal_message WHERE appeal_id IN ('
			. $this->db()->quote($appealIds) . ') GROUP BY appeal_id') : [];
	}
}
