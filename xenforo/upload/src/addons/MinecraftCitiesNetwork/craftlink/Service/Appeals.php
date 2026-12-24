<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage as AttachmentHandler;
use MinecraftCitiesNetwork\craftlink\Entity\Action;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\AppealMessage;
use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use XF\Db\AbstractAdapter;
use XF\Entity\User;
use XF\Phrase;
use XF\PrintableException;
use XF\Repository\UserAlertRepository;
use XF\Service\AbstractService;
use XF\Service\Attachment\PreparerService;

/** Opens, answers and decides appeals, and tells the other side. */
class Appeals extends AbstractService
{
	public const MAX_MESSAGE = 2000;
	public const CONTENT_TYPE = 'mcn_craftlink_appeal';

	/**
	 * @param array $answers from AppealForm, already checked; empty when there is a message instead
	 * @param string $hash what the files were uploaded under
	 * @param LinkCode|null $code from a ban screen, for a member linked to another Minecraft account. It is used up.
	 * @throws PrintableException when the member can't appeal it now
	 */
	public function open(User $user, Punishment $punishment, string $message, array $answers = [], string $hash = '', ?LinkCode $code = null): Appeal
	{
		$message = $answers ? '' : $this->cleanMessage($message);

		return $this->db()->executeTransaction(function () use ($user, $punishment, $message, $answers, $hash, $code)
		{
			$this->lockPunishment($punishment->source, $punishment->source_id);
			$this->refuse($this->getAppealRepo()->problem($user, $punishment, $code));

			/** @var Appeal $appeal */
			$appeal = $this->em()->create('MinecraftCitiesNetwork\craftlink:Appeal');
			$appeal->bulkSet($punishment->getCopy() + ['user_id' => $user->user_id, 'username' => $user->username]);
			$appeal->save(true, false);
			$opening = $this->addMessage($appeal, $user, $message, $answers);
			if ($code)
			{
				$code->delete(true, false);
			}
			if ($hash !== '' && array_column($answers, 'files'))
			{
				/** @var PreparerService $files */
				$files = $this->service(PreparerService::class);
				$opening->fastUpdate('attach_count', $files->associateAttachmentsWithContent($hash, AttachmentHandler::CONTENT_TYPE, $opening->message_id));
			}

			return $appeal;
		});
	}

	/** @throws PrintableException when it is decided or over, or the message is empty or too long */
	public function reply(Appeal $appeal, User $by, string $message): AppealMessage
	{
		$message = $this->cleanMessage($message);

		return $this->db()->executeTransaction(function () use ($appeal, $by, $message)
		{
			$this->lockOpen($appeal);
			$reply = $this->addMessage($appeal, $by, $message);
			if ($reply->is_staff)
			{
				$this->tellPlayer($appeal, 'reply', $message);
			}
			else
			{
				$this->alertStaff($appeal, $by);
			}

			return $reply;
		});
	}

	/**
	 * Asks a game server to lift or change the punishment. The appeal is accepted once a server has done it.
	 *
	 * @param string $action 'lift' or 'change'
	 * @param array{reason?: string, end_date?: int} $changes as ActionRepository::request() takes them
	 * @param string $message a last message to the player, or ''
	 * @throws PrintableException when it can't be asked for
	 */
	public function accept(Appeal $appeal, User $by, string $action, array $changes, string $message): Action
	{
		$message = $this->cleanMessage($message, true);
		$actions = $this->getActionRepo();
		$actions->expire();

		return $this->db()->executeTransaction(function () use ($actions, $appeal, $by, $action, $changes, $message)
		{
			$this->lockForDecision($appeal, $by);
			$asked = $actions->request($by, $appeal->Punishment, $action, $changes, $appeal->appeal_id);
			if ($message !== '')
			{
				$this->addMessage($appeal, $by, $message);
				$this->tellPlayer($appeal, 'reply', $message);
			}

			return $asked;
		});
	}

	/**
	 * Records what a staff member thinks, in place of what they said before. It decides nothing, and nobody is told.
	 *
	 * @param bool|null $for null takes their vote back
	 * @throws PrintableException when it is decided or over, or they may not handle it
	 */
	public function vote(Appeal $appeal, User $by, ?bool $for): void
	{
		$this->db()->executeTransaction(function (AbstractAdapter $db) use ($appeal, $by, $for)
		{
			$this->lockOpen($appeal);
			$this->refuse($this->getAppealRepo()->isHandler($by, $appeal) ? null : \XF::phrase('mcn_craftlink_action_no_permission'));
			$db->delete(AppealRepository::VOTE_TABLE, 'appeal_id = ? AND user_id = ?', [$appeal->appeal_id, $by->user_id]);
			if ($for !== null)
			{
				$vote = $this->em()->create('MinecraftCitiesNetwork\craftlink:AppealVote');
				$vote->bulkSet(['appeal_id' => $appeal->appeal_id, 'user_id' => $by->user_id, 'username' => $by->username, 'is_for' => $for]);
				$vote->save(true, false);
			}
		});
	}

	/** @throws PrintableException when it can't be denied now */
	public function deny(Appeal $appeal, User $by, string $message): void
	{
		$message = $this->cleanMessage($message, true);

		$this->db()->executeTransaction(function () use ($appeal, $by, $message)
		{
			$this->lockForDecision($appeal, $by);
			if ($message !== '')
			{
				$this->addMessage($appeal, $by, $message);
			}
			$appeal->bulkSet([
				'state' => 'denied',
				'decide_date' => \XF::$time,
				'decide_user_id' => $by->user_id,
				'decide_username' => $by->username,
			]);
			$appeal->save(true, false);
			$this->tellPlayer($appeal, 'denied', $message);
		});
	}

	/** @throws PrintableException when it isn't denied, its punishment is over, or a newer one is open */
	public function reopen(Appeal $appeal, User $by): void
	{
		$this->db()->executeTransaction(function () use ($appeal, $by)
		{
			$this->lockPunishment($appeal->source, $appeal->source_id);
			$state = $this->db()->fetchOne('SELECT state FROM ' . AppealRepository::TABLE . ' WHERE appeal_id = ? FOR UPDATE', $appeal->appeal_id);
			$this->refuse($this->getAppealRepo()->isHandler($by, $appeal) ? null : \XF::phrase('mcn_craftlink_action_no_permission'));
			$this->refuse($state === 'denied' ? null : \XF::phrase('mcn_craftlink_appeal_not_denied'));
			$active = $appeal->Punishment && $appeal->Punishment->getState() === 'active';
			$this->refuse($active ? null : \XF::phrase('mcn_craftlink_action_not_active'));
			$this->refuse($this->getAppealRepo()->openFor($appeal->source, $appeal->source_id) ? \XF::phrase('mcn_craftlink_appeal_already_open') : null);

			$lastByStaff = (bool) $this->db()->fetchOne('SELECT is_staff FROM xf_mcn_craftlink_appeal_message WHERE appeal_id = ? ORDER BY message_id DESC LIMIT 1', $appeal->appeal_id);
			// Without a date of decision there is no wait either.
			$appeal->bulkSet(['state' => 'open', 'decide_date' => 0, 'decide_user_id' => 0, 'decide_username' => '', 'awaiting_staff' => !$lastByStaff]);
			$appeal->save(true, false);
			$this->tellPlayer($appeal, 'reopened');
		});
	}

	/**
	 * Accepts the appeal that a staff action was asked for, now that a server has done it. Runs in the
	 * transaction that stores the server's answer.
	 *
	 * @param array $action the action's row
	 */
	public function actionFinished(array $action): void
	{
		$db = $this->db();
		// Past any copy in memory: this can run a second time after a deadlock. And an answer can come
		// after 15 minutes, when staff may have decided otherwise.
		if ($db->fetchOne('SELECT state FROM ' . AppealRepository::TABLE . ' WHERE appeal_id = ? FOR UPDATE', $action['appeal_id']) !== 'open')
		{
			return;
		}
		$db->update(AppealRepository::TABLE, [
			'state' => 'accepted',
			'outcome' => $action['action'] === 'lift' ? 'lifted' : 'changed',
			'decide_date' => \XF::$time,
			'decide_user_id' => $action['user_id'],
			'decide_username' => $action['username'],
		], 'appeal_id = ?', $action['appeal_id']);
		$this->em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:Appeal');

		/** @var Appeal $appeal */
		$appeal = $this->em()->find('MinecraftCitiesNetwork\craftlink:Appeal', $action['appeal_id']);
		$this->tellPlayer($appeal, 'accepted');
	}

	/**
	 * @param bool $optional whether it may be empty
	 * @throws PrintableException when it is empty or too long
	 */
	public function cleanMessage(string $message, bool $optional = false): string
	{
		// Browsers send a line break as two characters but count it as one.
		$message = trim(str_replace("\r", '', $message));
		if ($message === '' && !$optional)
		{
			throw new PrintableException(\XF::phrase('please_enter_valid_message'));
		}
		if (mb_strlen($message, 'UTF-8') > self::MAX_MESSAGE)
		{
			throw new PrintableException(\XF::phrase('please_enter_message_with_no_more_than_x_characters', ['count' => self::MAX_MESSAGE]));
		}
		return $message;
	}

	protected function addMessage(Appeal $appeal, User $by, string $message, array $answers = []): AppealMessage
	{
		/** @var AppealMessage $entity */
		$entity = $this->em()->create('MinecraftCitiesNetwork\craftlink:AppealMessage');
		$entity->bulkSet([
			'appeal_id' => $appeal->appeal_id,
			'user_id' => $by->user_id,
			'username' => $by->username,
			'is_staff' => $by->user_id !== $appeal->user_id,
			'message' => $message,
			'answers' => $answers ?: null,
		]);
		$entity->save(true, false);

		$appeal->last_message_date = \XF::$time;
		$appeal->awaiting_staff = !$entity->is_staff;
		$appeal->saveIfChanged($saved, true, false);

		return $entity;
	}

	/**
	 * Holds the appeal until the transaction ends, so of a reply and a decision at once the second sees
	 * the first. The punishment goes first, as in everything else that locks both.
	 *
	 * @throws PrintableException when it is no longer open
	 */
	protected function lockOpen(Appeal $appeal): void
	{
		$this->lockPunishment($appeal->source, $appeal->source_id);
		$state = $this->db()->fetchOne('SELECT state FROM ' . AppealRepository::TABLE . ' WHERE appeal_id = ? FOR UPDATE', $appeal->appeal_id);
		$this->refuse($state !== 'open' || $appeal->isEnded() ? \XF::phrase('mcn_craftlink_appeal_closed') : null);
	}

	/** @throws PrintableException when this member can't decide it now */
	protected function lockForDecision(Appeal $appeal, User $by): void
	{
		$this->lockOpen($appeal);
		$this->refuse($this->getAppealRepo()->isHandler($by, $appeal) ? null : \XF::phrase('mcn_craftlink_action_no_permission'));
		$appeal->Punishment->clearCache('PendingAction');
		$this->refuse($appeal->Punishment->getPendingAction() ? \XF::phrase('mcn_craftlink_action_pending') : null);
	}

	protected function lockPunishment(string $source, int $sourceId): void
	{
		$this->db()->fetchOne('SELECT 1 FROM ' . PunishmentRepository::TABLE . ' WHERE source = ? AND source_id = ? FOR UPDATE', [$source, $sourceId]);
	}

	/** @throws PrintableException */
	protected function refuse(?Phrase $problem): void
	{
		if ($problem)
		{
			throw new PrintableException($problem);
		}
	}

	/**
	 * Alerts and emails the player. Never names the staff member: the player may not be allowed to know.
	 *
	 * @param string $action 'reply', 'accepted', 'denied' or 'reopened'
	 * @param string $message what staff wrote with it, for the email
	 */
	protected function tellPlayer(Appeal $appeal, string $action, string $message = ''): void
	{
		$player = $appeal->User;
		if (!$player)
		{
			return;
		}
		$this->getAlertRepo()->alert($player, 0, '', self::CONTENT_TYPE, $appeal->appeal_id, $action);

		if ($action !== 'reopened' && $appeal->email && $player->email && $player->user_state === 'valid' && !$player->is_banned)
		{
			$this->app->mailer()->newMail()
				->setToUser($player)
				->setTemplate($action === 'reply' ? 'mcn_craftlink_appeal_reply' : 'mcn_craftlink_appeal_decided', ['appeal' => $appeal, 'message' => $message])
				->queue();
		}
	}

	/** Tells the staff who have already written in it, as long as they still handle appeals. */
	protected function alertStaff(Appeal $appeal, User $player): void
	{
		$staffIds = $this->db()->fetchAllColumn('SELECT DISTINCT user_id FROM xf_mcn_craftlink_appeal_message WHERE appeal_id = ? AND is_staff = 1', $appeal->appeal_id);
		foreach ($this->em()->findByIds('XF:User', $staffIds) AS $staff)
		{
			if ($staff->canHandleCraftLinkAppeals())
			{
				$this->getAlertRepo()->alert($staff, $player->user_id, $player->username, self::CONTENT_TYPE, $appeal->appeal_id, 'answer');
			}
		}
	}

	protected function getActionRepo(): ActionRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
	}

	protected function getAlertRepo(): UserAlertRepository
	{
		return $this->repository('XF:UserAlert');
	}

	protected function getAppealRepo(): AppealRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
	}
}
