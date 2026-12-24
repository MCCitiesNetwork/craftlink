<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use MinecraftCitiesNetwork\craftlink\Entity\Action;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Service\Appeals;
use XF\Db\AbstractAdapter;
use XF\Entity\User;
use XF\Mvc\Entity\Finder;
use XF\Mvc\Entity\Repository;
use XF\PrintableException;
use XF\Repository\UserAlertRepository;

/**
 * What staff ask game servers to do to punishments. The punishment itself changes only when a server
 * has answered. A row is never deleted, so the table is also the log.
 */
class ActionRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_action';
	/** How long servers may take to answer before it counts as not confirmed. */
	public const LIFETIME = 900;
	public const JOB_TYPES = ['punishment_action', 'deportation_action'];
	/** What a server can say it is able to do. */
	public const ABILITIES = ['punishment', 'deportation'];
	public const REFUSALS = ['expired', 'not_found', 'changed_since', 'is_deportation', 'not_deported', 'mute_not_active', 'mute_unknown', 'invalid', 'failed'];
	public const WARNINGS = ['mute_not_ended', 'mute_not_updated', 'group_not_removed', 'other'];
	public const MAX_REASON = 256;
	/** Deportation adds up to 83 characters of its own to the mute. */
	public const MAX_DEPORTATION_REASON = 173;
	/** The end of the year 9999: later ones can't be shown. */
	private const MAX_END = 253402300799;

	/**
	 * Queues it for a game server.
	 *
	 * @param array{reason?: string, end_date?: int} $changes empty to lift; an end_date of 0 is permanent
	 * @param int $appealId the appeal it accepts, on whose page staff needn't be able to view punishments
	 * @throws PrintableException when it can't be asked for
	 */
	public function request(User $by, Punishment $punishment, string $action, array $changes, int $appealId = 0): Action
	{
		$this->expire();

		return $this->db()->executeTransaction(function (AbstractAdapter $db) use ($by, $punishment, $action, $changes, $appealId)
		{
			// Of two staff asking at once, the second waits here, then finds the first one's.
			$db->fetchOne('SELECT 1 FROM ' . PunishmentRepository::TABLE . ' WHERE punishment_id = ? FOR UPDATE', $punishment->punishment_id);
			$problem = $this->problem($by, $punishment, $action, $changes, $appealId > 0);
			if ($problem !== null)
			{
				throw new PrintableException(\XF::phrase($problem));
			}
			$changes = $this->realChanges($punishment, $changes);

			/** @var Action $entity */
			$entity = $this->em->create('MinecraftCitiesNetwork\craftlink:Action');
			$entity->bulkSet($punishment->getCopy() + [
				'appeal_id' => $appealId,
				'action' => $action,
				'new_reason' => $changes['reason'] ?? null,
				'new_end_date' => $changes['end_date'] ?? null,
				'user_id' => $by->user_id,
				'username' => $by->username,
				'expiry_date' => \XF::$time + self::LIFETIME,
			]);

			$expected = array_intersect_key(['reason' => $punishment->reason, 'end_date' => $punishment->end_date], $changes);
			/** @var JobRepository $jobs */
			$jobs = $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
			$entity->job_id = $jobs->queue($this->ability($punishment) . '_action', $punishment->minecraft_uuid, $punishment->minecraft_name, [
				'source' => $punishment->source,
				'id' => $punishment->source_id,
				'type' => $punishment->punishment_type,
				'action' => $action,
				'expected' => $this->forServer($expected),
				'changes' => $this->forServer($changes),
				'operator' => ['name' => $by->username, 'uuid' => $by->CraftLink ? $by->CraftLink->minecraft_uuid : null],
			]);
			$entity->save(true, false);
			$punishment->clearCache('PendingAction');

			return $entity;
		});
	}

	/**
	 * Why this can't be asked for, as a phrase name, or null when it can.
	 *
	 * @param bool $forAppeal whether it accepts an appeal
	 */
	public function problem(User $by, Punishment $punishment, string $action, array $changes, bool $forAppeal = false): ?string
	{
		$changes = $this->realChanges($punishment, $changes);
		$allowed = $forAppeal || $by->canViewCraftLinkPunishments();
		foreach ($action === 'lift' ? ['liftPunishments'] : array_keys($changes) AS $needed)
		{
			$permission = ['reason' => 'changePunishmentReason', 'end_date' => 'changePunishmentEnd'][$needed] ?? $needed;
			$allowed = $allowed && $by->hasPermission('mcnCraftlink', $permission);
		}
		if (!$by->user_id || !$allowed)
		{
			return 'mcn_craftlink_action_no_permission';
		}
		$problem = $this->blocked($by, $punishment);
		if ($problem !== null)
		{
			return $problem;
		}
		if ($action !== 'lift' && !$changes)
		{
			return 'mcn_craftlink_action_nothing';
		}
		$problem = isset($changes['reason']) ? $this->reasonProblem($changes['reason'], $punishment->punishment_type) : null;
		if ($problem !== null)
		{
			return $problem;
		}
		if (!empty($changes['end_date']) && ($changes['end_date'] <= \XF::$time || $changes['end_date'] > self::MAX_END))
		{
			return 'mcn_craftlink_action_end_past';
		}
		return null;
	}

	/** Why nothing at all can be asked for this punishment now, as a phrase name, or null. */
	public function blocked(User $by, Punishment $punishment): ?string
	{
		if ($this->isOwn($by, $punishment))
		{
			return 'mcn_craftlink_action_own';
		}
		// Read again rather than from the entity, which may be from before another's request or a report.
		$db = $this->db();
		if ($db->fetchOne('SELECT 1 FROM ' . self::TABLE . " WHERE source = ? AND source_id = ? AND state = 'pending' AND expiry_date > ?",
			[$punishment->source, $punishment->source_id, \XF::$time]))
		{
			return 'mcn_craftlink_action_pending';
		}
		if ($punishment->getState() !== 'active'
			|| !$db->fetchOne('SELECT 1 FROM ' . PunishmentRepository::TABLE . ' WHERE punishment_id = ? AND is_lifted = 0', $punishment->punishment_id))
		{
			return 'mcn_craftlink_action_not_active';
		}
		/** @var ServerRepository $servers */
		$servers = $this->repository('MinecraftCitiesNetwork\craftlink:ServerRepository');
		return $servers->canAct($this->ability($punishment)) ? null : 'mcn_craftlink_action_no_server';
	}

	/** Whether the punishment was given to this member's own Minecraft account. */
	public function isOwn(User $user, Punishment $punishment): bool
	{
		return $user->CraftLink && $user->CraftLink->minecraft_uuid === $punishment->minecraft_uuid;
	}

	/**
	 * Stores a server's answer. False when the server doesn't hold the job, or it was already answered.
	 *
	 * @param array $result as in the contract, already checked
	 */
	public function finish(int $jobId, int $apiKeyId, array $result): bool
	{
		// A report storing the same punishment can deadlock with this; the loser tries again.
		return $this->db()->executeTransaction(function (AbstractAdapter $db) use ($jobId, $apiKeyId, $result)
		{
			$held = $db->fetchOne('SELECT 1 FROM ' . JobRepository::TABLE . ' WHERE job_id = ? AND claimed_by = ? AND job_type IN (' . $db->quote(self::JOB_TYPES) . ') FOR UPDATE',
				[$jobId, $apiKeyId]);
			$row = $held ? $db->fetchRow('SELECT * FROM ' . self::TABLE . ' WHERE job_id = ? FOR UPDATE', $jobId) : null;
			if (!$row)
			{
				return false;
			}

			// A late answer still counts, after it was marked unconfirmed.
			$db->update(self::TABLE, [
				'state' => ['done' => 'done', 'already_lifted' => 'already', 'refused' => 'refused'][$result['code']],
				'refusal' => $result['code'] === 'refused' ? $result['reason'] : '',
				'warnings' => implode(',', $result['warnings']),
				'api_key_id' => $apiKeyId,
				'finish_date' => \XF::$time,
			], 'action_id = ?', $row['action_id']);
			$db->delete(JobRepository::TABLE, 'job_id = ?', $jobId);
			$this->applyToPunishment($row, $result);
			if ($result['code'] === 'refused')
			{
				$this->alertStaff($row, 'refused');
			}
			else if ($result['warnings'])
			{
				$this->alertStaff($row, 'warning');
			}
			// A change to one that was lifted meanwhile did nothing, so its appeal wasn't accepted.
			if ($row['appeal_id'] && ($result['code'] === 'done' || $result['code'] === 'already_lifted' && $row['action'] === 'lift'))
			{
				/** @var Appeals $appeals */
				$appeals = $this->app()->service('MinecraftCitiesNetwork\craftlink:Appeals');
				$appeals->actionFinished($row);
			}

			return true;
		}, AbstractAdapter::ALLOW_DEADLOCK_RERUN);
	}

	/** Marks those past their time unconfirmed, and stops handing them out. */
	public function expire(): void
	{
		$db = $this->db();
		$expired = $db->fetchAllKeyed('SELECT * FROM ' . self::TABLE . " WHERE state = 'pending' AND expiry_date <= ?", 'action_id', \XF::$time);
		if (!$expired)
		{
			return;
		}
		$db->executeTransaction(function (AbstractAdapter $db) use ($expired)
		{
			// The job stays, so a late answer still finds it. Jobs first, in the order finish() locks them.
			$db->update(JobRepository::TABLE, ['failed' => 1], 'job_id IN (' . $db->quote(array_column($expired, 'job_id')) . ')');
			foreach ($expired AS $id => $row)
			{
				// One at a time, so of two servers finding it at once only one sends the alert.
				if ($db->update(self::TABLE, ['state' => 'unconfirmed', 'finish_date' => \XF::$time], "action_id = ? AND state = 'pending'", $id))
				{
					$this->alertStaff($row, 'unconfirmed');
				}
			}
		}, AbstractAdapter::ALLOW_DEADLOCK_RERUN);
	}

	/** Tells who asked for it. The alert reads the action itself, so it says what is true when it is read. */
	protected function alertStaff(array $action, string $alert): void
	{
		$user = $this->em->find('XF:User', $action['user_id']);
		if ($user)
		{
			/** @var UserAlertRepository $alerts */
			$alerts = $this->repository('XF:UserAlert');
			$alerts->alert($user, 0, '', 'mcn_craftlink_action', $action['action_id'], $alert);
		}
	}

	/** The newest first, for the log. */
	public function findForLog(): Finder
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:Action')
			->with(['User', 'Punishment'])
			->order([['create_date', 'DESC'], ['action_id', 'DESC']]);
	}

	/** The punishment's row after an answer. Its report_date is left alone: that is for the servers' own reports. */
	protected function applyToPunishment(array $action, array $result): void
	{
		if ($result['code'] === 'refused')
		{
			return;
		}
		$db = $this->db();
		$known = $db->fetchRow('SELECT * FROM ' . PunishmentRepository::TABLE . ' WHERE source = ? AND source_id = ? FOR UPDATE', [$action['source'], $action['source_id']]);
		if (!$known)
		{
			return;
		}

		if ($action['action'] === 'change')
		{
			$now = $result['punishment'];
			$reason = $now['reason'] ?? $action['new_reason'] ?? $known['reason'];
			$row = [
				'reason' => PunishmentRepository::isShortened($reason, $known['reason']) ? $known['reason'] : $reason,
				'end_date' => $now ? (int) $now['ends_at'] : $action['new_end_date'] ?? $known['end_date'],
			];
			if ($result['code'] === 'already_lifted')
			{
				$row['is_lifted'] = 1;
			}
		}
		else
		{
			$row = ['is_lifted' => 1];
			// One already lifted may have been lifted in game, so nobody is credited.
			if ($result['code'] === 'done')
			{
				$link = $db->fetchRow('SELECT minecraft_uuid, minecraft_name FROM xf_mcn_craftlink_link WHERE user_id = ?', $action['user_id']);
				$row += [
					'lifted_date' => \XF::$time,
					'lifted_by_user_id' => $action['user_id'],
					'lifted_by_username' => $action['username'],
					'lifted_by_uuid' => $link['minecraft_uuid'] ?? '',
					'lifted_by_name' => $link['minecraft_name'] ?? '',
				];
			}
		}
		$db->update(PunishmentRepository::TABLE, $row, 'punishment_id = ?', $known['punishment_id']);
	}

	/** Only the fields whose new value differs, so one that staff left alone is neither checked nor sent. */
	protected function realChanges(Punishment $punishment, array $changes): array
	{
		return array_filter(array_intersect_key($changes, ['reason' => 1, 'end_date' => 1]),
			fn($value, string $field) => $value !== $punishment->get($field), ARRAY_FILTER_USE_BOTH);
	}

	protected function reasonProblem(string $reason, string $type): ?string
	{
		if (trim($reason) === '')
		{
			return 'mcn_craftlink_action_reason_empty';
		}
		$deportation = $type === 'deportation';
		// Deportation counts as Java does: two for a character outside the basic plane.
		$length = $deportation ? strlen(mb_convert_encoding($reason, 'UTF-16LE', 'UTF-8')) / 2 : mb_strlen($reason, 'UTF-8');
		if ($length > ($deportation ? self::MAX_DEPORTATION_REASON : self::MAX_REASON))
		{
			return 'mcn_craftlink_action_reason_long';
		}
		// LibertyBans would fill in %VARIABLES%, and a mute with Deportation's wording counts as a deportation for good.
		return preg_match('/\R|%[A-Za-z0-9_]+%/u', $reason) || $type === 'mute' && str_starts_with($reason, 'Deportation: ')
			? 'mcn_craftlink_action_reason_text' : null;
	}

	/** Which of ABILITIES a server needs for this punishment. */
	protected function ability(Punishment $punishment): string
	{
		return $punishment->punishment_type === 'deportation' ? 'deportation' : 'punishment';
	}

	/** An object, so that none encodes as {} rather than []. */
	protected function forServer(array $fields): object
	{
		if (array_key_exists('end_date', $fields))
		{
			$fields['ends_at'] = $fields['end_date'] ?: null;
			unset($fields['end_date']);
		}
		return (object) $fields;
	}
}
