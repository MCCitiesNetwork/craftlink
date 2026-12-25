<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage as AttachmentHandler;
use MinecraftCitiesNetwork\craftlink\ControllerPlugin\PunishmentChangePlugin;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\AppealMessage;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use MinecraftCitiesNetwork\craftlink\Service\Appeals as AppealsService;
use XF\Api\Controller\AbstractController;
use XF\ControllerPlugin\AttachmentPlugin;
use XF\Entity\Attachment;
use XF\Mvc\ParameterBag;
use XF\Mvc\Reply\AbstractReply;
use XF\Phrase;
use XF\PrintableException;
use XF\Service\FloodCheckService;

/**
 * api/craftlink/appeals: lets a staff bot show appeals, pass on votes and, with a scope of its own, reply to
 * and decide them. See docs/bot-api.md.
 *
 * Every call is made as a forum member, whose permissions decide. A key that bypasses permissions reads
 * everything, but still votes and decides only as a member who may.
 */
class Appeals extends AbstractController
{
	private const PER_PAGE = 50;
	private const DECIDE_SCOPE = 'craftlink:appeals_decide';

	/** What can stop a reply or a decision: each phrase's code and HTTP status. Nothing is stored after any of them. */
	private const PROBLEMS = [
		'mcn_craftlink_action_no_permission' => ['craftlink_no_permission', 403],
		'mcn_craftlink_action_own' => ['craftlink_action_own', 403],
		'mcn_craftlink_appeal_closed' => ['craftlink_appeal_closed', 409],
		'mcn_craftlink_action_pending' => ['craftlink_action_pending', 409],
		'mcn_craftlink_action_not_active' => ['craftlink_action_not_active', 409],
		'mcn_craftlink_action_no_server' => ['craftlink_action_no_server', 409],
		'mcn_craftlink_refusal_changed_since' => ['craftlink_changed_since', 409],
		'mcn_craftlink_action_nothing' => ['craftlink_action_nothing', 400],
		'mcn_craftlink_action_end_past' => ['craftlink_action_end_past', 400],
		'mcn_craftlink_action_reason_empty' => ['craftlink_action_reason_empty', 400],
		'mcn_craftlink_action_reason_long' => ['craftlink_action_reason_long', 400],
		'mcn_craftlink_action_reason_text' => ['craftlink_action_reason_text', 400],
		'mcn_craftlink_invalid_action_api' => ['craftlink_invalid_action', 400],
		'mcn_craftlink_invalid_change_api' => ['craftlink_invalid_change', 400],
		'please_enter_valid_message' => ['craftlink_invalid_message', 400],
		'please_enter_message_with_no_more_than_x_characters' => ['craftlink_invalid_message', 400],
	];

	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertApiScope('craftlink:appeals');
	}

	/** The undecided ones, oldest first. */
	public function actionGet(ParameterBag $params)
	{
		if ($params->appeal_id)
		{
			return $this->rerouteController(__CLASS__, 'getOne', $params);
		}
		if (\XF::isApiCheckingPermissions() && !\XF::visitor()->canHandleCraftLinkAppeals())
		{
			return $this->refusal('craftlink_no_permission');
		}

		$page = $this->filterPage();
		$finder = $this->getAppealRepo()->findForStaff('open');
		$total = $finder->total();
		$this->assertValidApiPage($page, self::PER_PAGE, $total);
		$appeals = $finder->resetOrder()->order('appeal_id')->limitByPage($page, self::PER_PAGE)->fetch();

		return $this->apiResult([
			'appeals' => $this->summaries($appeals->toArray()),
			'pagination' => $this->getPaginationData($appeals, $page, self::PER_PAGE, $total),
		]);
	}

	public function actionGetOne(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		$messages = [];
		foreach ($this->getAppealRepo()->findMessages($appeal)->fetch() AS $message)
		{
			$messages[] = $this->messageBody($appeal, $message);
		}

		return $this->apiResult(['appeal' => $this->summaries([$appeal])[0] + ['messages' => $messages]]);
	}

	/** One of the appeal's files, as it is and not as JSON. */
	public function actionGetFile(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		/** @var Attachment|null $file */
		$file = $this->em()->find('XF:Attachment', $this->filter('file_id', 'uint'));
		$message = $file && $file->content_type === AttachmentHandler::CONTENT_TYPE ? $file->Container : null;
		if (!$message || $message->appeal_id !== $appeal->appeal_id)
		{
			return $this->notFound();
		}

		/** @var AttachmentPlugin $plugin */
		$plugin = $this->plugin(AttachmentPlugin::class);
		return $plugin->displayAttachment($file);
	}

	public function actionPostVote(ParameterBag $params)
	{
		$this->actAsMember('vote');

		$appeal = $this->assertAppeal($params);
		$vote = $this->request->get('vote');
		if (!in_array($vote, ['for', 'against', 'none'], true))
		{
			return $this->refusal('craftlink_invalid_vote');
		}
		if (!$appeal->canVote())
		{
			return $this->refusal('craftlink_appeal_closed');
		}
		try
		{
			$this->getAppeals()->vote($appeal, \XF::visitor(), $vote === 'none' ? null : $vote === 'for');
		}
		catch (PrintableException $decidedMeanwhile)
		{
			return $this->refusal('craftlink_appeal_closed');
		}

		return $this->apiResult(['appeal' => $this->summaries([$appeal])[0]]);
	}

	public function actionPostReply(ParameterBag $params)
	{
		return $this->decide($params, function (Appeal $appeal)
		{
			$message = $this->getAppeals()->cleanMessage($this->messageInput());
			// Together, so that a reply that is refused after all doesn't start the wait.
			return $this->app()->db()->executeTransaction(function () use ($appeal, $message)
			{
				$wait = $this->secondsToWait();
				if ($wait)
				{
					return $this->apiError(\XF::phrase('must_wait_x_seconds_before_performing_this_action', ['count' => $wait]),
						'craftlink_too_soon', ['seconds' => $wait], 429);
				}
				$this->getAppeals()->reply($appeal, \XF::visitor(), $message);
				return null;
			});
		});
	}

	public function actionPostDeny(ParameterBag $params)
	{
		return $this->decide($params, fn(Appeal $appeal) => $this->getAppeals()->deny($appeal, \XF::visitor(), $this->messageInput()));
	}

	/** Asks a game server to lift or change the punishment. The appeal stays open until one has. */
	public function actionPostAccept(ParameterBag $params)
	{
		return $this->decide($params, function (Appeal $appeal)
		{
			$action = $this->request->get('action');
			if (!in_array($action, ['lift', 'change'], true))
			{
				throw new PrintableException(\XF::phrase('mcn_craftlink_invalid_action_api'));
			}
			$changes = $action === 'change' ? $this->changesInput($appeal->Punishment) : [];
			$this->getAppeals()->accept($appeal, \XF::visitor(), $action, $changes, $this->messageInput());
		});
	}

	/**
	 * Does something to an open appeal as the member the call is made for, who must handle it. The forum's own
	 * rules apply, whatever the key may do.
	 *
	 * @param \Closure(Appeal): mixed $do may return an error reply
	 */
	protected function decide(ParameterBag $params, \Closure $do): AbstractReply
	{
		$this->assertApiScope(self::DECIDE_SCOPE);
		$this->actAsMember('decide');
		// The forum's pages ask for this too, but XenForo's API never does.
		$visitor = \XF::visitor();
		if ($visitor->user_id && empty($visitor->Option->use_tfa) && \XF::config('enableTfa') && $visitor->hasPermission('general', 'requireTfa'))
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_two_step_api'), 'craftlink_two_step_needed', null, 403);
		}
		$appeal = $this->assertAppeal($params);

		try
		{
			if (!$appeal->canVote())
			{
				throw new PrintableException(\XF::phrase('mcn_craftlink_appeal_closed'));
			}
			$reply = $do($appeal);
		}
		catch (PrintableException $e)
		{
			$phrase = $e->getMessages()[0] ?? null;
			$problem = $phrase instanceof Phrase ? self::PROBLEMS[$phrase->getName()] ?? null : null;
			if (!$problem)
			{
				throw $e;
			}
			return $this->apiError($phrase, $problem[0], null, $problem[1]);
		}

		return $reply instanceof AbstractReply ? $reply : $this->apiResult(['appeal' => $this->summaries([$appeal])[0]]);
	}

	/**
	 * What the call does is the member's own doing, whatever the key may do. XenForo skips these checks for a key
	 * that bypasses permissions.
	 */
	protected function actAsMember(string $action): void
	{
		\XF::setApiBypassPermissions(false);
		$this->assertUserState($action);
		$this->assertViewingPermissions($action);
		$this->assertNotSecurityLocked($action);
	}

	/**
	 * The message, which may be empty but must be there: XenForo drops a body it can't read, and staff must not
	 * decide without the words they meant to add.
	 *
	 * @throws PrintableException
	 */
	protected function messageInput(): string
	{
		$message = $this->request->get('message', null);
		if (!is_string($message) || !mb_check_encoding($message, 'UTF-8'))
		{
			throw new PrintableException(\XF::phrase('please_enter_valid_message'));
		}
		return $this->filter('message', 'str');
	}

	/**
	 * The new reason and end, as ActionRepository takes them. Each comes with the value it replaces, so that nobody
	 * undoes a change they haven't seen.
	 *
	 * @return array{reason?: string, end_date?: int}
	 * @throws PrintableException
	 */
	protected function changesInput(Punishment $punishment): array
	{
		$changes = [];
		if ($this->request->exists('reason'))
		{
			// Not through a filter, which would alter a reason that has spaces around it.
			$expected = $this->request->get('expected_reason');
			if (!is_string($expected) || !is_string($this->request->get('reason')))
			{
				throw new PrintableException(\XF::phrase('mcn_craftlink_invalid_change_api'));
			}
			$this->assertUnchanged($expected === $punishment->reason);
			$reason = $this->filter('reason', 'str');
			/** @var PunishmentChangePlugin $form */
			$form = $this->plugin('MinecraftCitiesNetwork\craftlink:PunishmentChangePlugin');
			if ($reason !== $form->asShown($punishment->reason))
			{
				$changes['reason'] = $reason;
			}
		}
		if ($this->request->exists('ends_at'))
		{
			$end = $this->dateInput('ends_at');
			$this->assertUnchanged($this->dateInput('expected_ends_at') === $punishment->end_date);
			// Staff choose whole minutes, so the same minute means it was left alone.
			if (intdiv($end, 60) !== intdiv($punishment->end_date, 60))
			{
				$changes['end_date'] = $end;
			}
		}
		return $changes;
	}

	/** Unix seconds, or 0 for permanent. Null is refused: it could mean either "permanent" or "leave it". */
	protected function dateInput(string $field): int
	{
		$date = filter_var($this->request->get($field), FILTER_VALIDATE_INT, ['options' => ['min_range' => 0]]);
		if ($date === false || is_bool($this->request->get($field)))
		{
			throw new PrintableException(\XF::phrase('mcn_craftlink_invalid_change_api'));
		}
		return $date;
	}

	protected function assertUnchanged(bool $unchanged): void
	{
		if (!$unchanged)
		{
			throw new PrintableException(\XF::phrase('mcn_craftlink_refusal_changed_since'));
		}
	}

	/** The forum's wait between a member's messages. Asking starts it. */
	protected function secondsToWait(): int
	{
		if (\XF::visitor()->hasPermission('general', 'bypassFloodCheck'))
		{
			return 0;
		}
		/** @var FloodCheckService $flood */
		$flood = $this->service(FloodCheckService::class);
		return $flood->checkFlooding('mcn_craftlink_appeal', \XF::visitor()->user_id, 30);
	}

	/**
	 * What the member could do to it, or null for a key that can't decide at all. One that waits for a game server
	 * doesn't count here: pending_action tells that.
	 */
	protected function actionsFor(Appeal $appeal): ?array
	{
		$token = \XF::accessToken();
		if (!($token && $token->hasScope(self::DECIDE_SCOPE)) && !\XF::apiKey()->hasScope(self::DECIDE_SCOPE))
		{
			return null;
		}
		$open = $appeal->canVote();
		$punishment = $appeal->Punishment;
		return [
			'reply' => $open,
			'deny' => $open,
			'lift' => $open && $punishment->canLift(),
			'change_reason' => $open && $punishment->canChangeReason(),
			'change_end' => $open && $punishment->canChangeEnd(),
		];
	}

	/**
	 * What a card shows. Appeals that the member may not handle are left out: their own, for one, whose votes
	 * are kept from them.
	 *
	 * @param Appeal[] $appeals
	 */
	protected function summaries(array $appeals): array
	{
		$appeals = array_filter($appeals, fn(Appeal $appeal) => $this->canRead($appeal));
		$ids = array_values(array_map(fn(Appeal $appeal) => $appeal->appeal_id, $appeals));
		$repo = $this->getAppealRepo();
		$votes = $repo->countVotes($ids);
		$own = $repo->votesOf(\XF::visitor(), $ids);
		$messages = $repo->countMessages($ids);

		$summaries = [];
		foreach ($appeals AS $appeal)
		{
			$id = $appeal->appeal_id;
			$punishment = $appeal->getShownPunishment();
			$pending = $appeal->getState() === 'open' ? $appeal->Punishment->getPendingAction() : null;
			$summaries[] = [
				'id' => $id,
				'url' => $this->app()->router('public')->buildLink('canonical:appeals', $appeal),
				'state' => $appeal->getState(),
				'outcome' => $appeal->outcome ?: null,
				'player' => ['uuid' => $appeal->minecraft_uuid, 'name' => $appeal->minecraft_name, 'forum_name' => $appeal->username],
				'punishment' => ['type' => $punishment->punishment_type, 'reason' => $punishment->reason,
					'started_at' => $punishment->start_date, 'ends_at' => $punishment->end_date ?: null],
				'opened_at' => $appeal->create_date,
				'decided_at' => $appeal->decide_date ?: null,
				'waiting_for' => $appeal->getState() !== 'open' ? null : ($appeal->awaiting_staff ? 'staff' : 'player'),
				'message_count' => $messages[$id] ?? 0,
				'votes' => $votes[$id] ?? ['for' => 0, 'against' => 0],
				'your_vote' => isset($own[$id]) ? ($own[$id] ? 'for' : 'against') : null,
				'can_vote' => $appeal->canVote(),
				'actions' => $this->actionsFor($appeal),
				'pending_action' => $pending ? $pending->action : null,
			];
		}
		return $summaries;
	}

	protected function messageBody(Appeal $appeal, AppealMessage $message): array
	{
		$files = $message->attach_count ? array_values($message->Attachments->toArray()) : [];

		return [
			'author' => (string) $appeal->getAuthorName($message),
			'is_staff' => $message->is_staff,
			'sent_at' => $message->message_date,
			'text' => $message->message,
			'answers' => array_map(fn(array $answer) => ['question' => $answer['question'], 'answer' => $answer['answer']], $message->answers ?: []),
			// Names only, for bots from before "attachments".
			'files' => array_map(fn(Attachment $file) => $file->filename, $files),
			'attachments' => array_map(fn(Attachment $file) => ['id' => $file->attachment_id, 'name' => $file->filename, 'size' => $file->file_size], $files),
		];
	}

	protected function canRead(Appeal $appeal): bool
	{
		return \XF::isApiBypassingPermissions() || $appeal->canHandle();
	}

	protected function assertAppeal(ParameterBag $params): Appeal
	{
		// Before the lookup, so that nobody else can find out which numbers exist.
		if (\XF::isApiCheckingPermissions() && !\XF::visitor()->canHandleCraftLinkAppeals())
		{
			throw $this->exception($this->refusal('craftlink_no_permission'));
		}
		/** @var Appeal|null $appeal */
		$appeal = $this->em()->find('MinecraftCitiesNetwork\craftlink:Appeal', (int) $params->appeal_id);
		if (!$appeal)
		{
			throw $this->exception($this->refusal('craftlink_appeal_not_found'));
		}
		if (!$this->canRead($appeal))
		{
			throw $this->exception($this->refusal('craftlink_no_permission'));
		}
		return $appeal;
	}

	protected function refusal(string $code): AbstractReply
	{
		[$phrase, $status] = [
			'craftlink_no_permission' => ['mcn_craftlink_action_no_permission', 403],
			'craftlink_appeal_not_found' => ['mcn_craftlink_appeal_not_found_api', 404],
			'craftlink_appeal_closed' => ['mcn_craftlink_appeal_closed_api', 409],
			'craftlink_invalid_vote' => ['mcn_craftlink_invalid_vote_api', 400],
		][$code];
		return $this->apiError(\XF::phrase($phrase), $code, null, $status);
	}

	protected function getAppeals(): AppealsService
	{
		return $this->service('MinecraftCitiesNetwork\craftlink:Appeals');
	}

	protected function getAppealRepo(): AppealRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
	}
}
