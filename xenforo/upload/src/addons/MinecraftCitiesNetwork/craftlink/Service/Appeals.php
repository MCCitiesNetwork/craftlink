<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage as AttachmentHandler;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\AppealMessage;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use XF\Db\AbstractAdapter;
use XF\Entity\User;
use XF\Phrase;
use XF\PrintableException;
use XF\Repository\UserAlertRepository;
use XF\Service\AbstractService;
use XF\Service\Attachment\PreparerService;

/** Opens and answers appeals, and tells the other side. */
class Appeals extends AbstractService
{
	public const MAX_MESSAGE = 2000;
	public const CONTENT_TYPE = 'mcn_craftlink_appeal';

	/**
	 * @param array $answers from AppealForm, already checked; empty when there is a message instead
	 * @param string $hash what the files were uploaded under
	 * @throws PrintableException when the member can't appeal it now
	 */
	public function open(User $user, Punishment $punishment, string $message, array $answers = [], string $hash = ''): Appeal
	{
		$message = $answers ? '' : $this->cleanMessage($message);

		return $this->db()->executeTransaction(function () use ($user, $punishment, $message, $answers, $hash)
		{
			$this->lockPunishment($punishment->source, $punishment->source_id);
			$this->refuse($this->getAppealRepo()->problem($user, $punishment));

			/** @var Appeal $appeal */
			$appeal = $this->em()->create('MinecraftCitiesNetwork\craftlink:Appeal');
			$appeal->bulkSet($punishment->getCopy() + ['user_id' => $user->user_id, 'username' => $user->username]);
			$appeal->save(true, false);
			$opening = $this->addMessage($appeal, $user, $message, $answers);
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
				$this->alertPlayer($appeal, 'reply');
			}
			else
			{
				$this->alertStaff($appeal, $by);
			}

			return $reply;
		});
	}

	/** @throws PrintableException when it is empty or too long */
	public function cleanMessage(string $message): string
	{
		// Browsers send a line break as two characters but count it as one.
		$message = trim(str_replace("\r", '', $message));
		if ($message === '')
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

	/** Never names the staff member: the player may not be allowed to know. */
	protected function alertPlayer(Appeal $appeal, string $action): void
	{
		if ($appeal->User)
		{
			$this->getAlertRepo()->alert($appeal->User, 0, '', self::CONTENT_TYPE, $appeal->appeal_id, $action);
		}
	}

	/** Tells the staff who have already written in it, as long as they still handle appeals. */
	protected function alertStaff(Appeal $appeal, User $player): void
	{
		$staffIds = $this->db()->fetchAllColumn('SELECT DISTINCT user_id FROM xf_mcn_craftlink_appeal_message WHERE appeal_id = ? AND is_staff = 1', $appeal->appeal_id);
		foreach ($this->em()->findByIds('XF:User', $staffIds) AS $staff)
		{
			if ($staff->hasPermission('mcnCraftlink', 'handleAppeals'))
			{
				$this->getAlertRepo()->alert($staff, $player->user_id, $player->username, self::CONTENT_TYPE, $appeal->appeal_id, 'answer');
			}
		}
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
