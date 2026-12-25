<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage as AttachmentHandler;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\AppealMessage;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use MinecraftCitiesNetwork\craftlink\Service\Appeals as AppealsService;
use XF\Api\Controller\AbstractController;
use XF\ControllerPlugin\AttachmentPlugin;
use XF\Entity\Attachment;
use XF\Mvc\ParameterBag;
use XF\Mvc\Reply\AbstractReply;
use XF\PrintableException;

/**
 * api/craftlink/appeals: lets a staff bot show appeals and pass on votes. See docs/bot-api.md.
 *
 * Every call is made as a forum member, whose permissions decide. A key that bypasses permissions reads
 * everything, but still votes only as a member who may.
 */
class Appeals extends AbstractController
{
	private const PER_PAGE = 50;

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
		// A vote is the member's own, whatever the key may do. XenForo skips this check for a key that bypasses permissions.
		\XF::setApiBypassPermissions(false);
		$this->assertUserState('vote');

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
			/** @var AppealsService $service */
			$service = $this->service('MinecraftCitiesNetwork\craftlink:Appeals');
			$service->vote($appeal, \XF::visitor(), $vote === 'none' ? null : $vote === 'for');
		}
		catch (PrintableException $decidedMeanwhile)
		{
			return $this->refusal('craftlink_appeal_closed');
		}

		return $this->apiResult(['appeal' => $this->summaries([$appeal])[0]]);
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

	protected function getAppealRepo(): AppealRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
	}
}
