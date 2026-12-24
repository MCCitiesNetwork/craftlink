<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage as AttachmentHandler;
use MinecraftCitiesNetwork\craftlink\ControllerPlugin\PunishmentChangePlugin;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\AppealCodeRepository;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use MinecraftCitiesNetwork\craftlink\Service\AppealForm;
use MinecraftCitiesNetwork\craftlink\Service\Appeals as AppealsService;
use MinecraftCitiesNetwork\craftlink\XF\Entity\User;
use XF\Mvc\Entity\Entity;
use XF\Mvc\ParameterBag;
use XF\Mvc\Reply\AbstractReply;
use XF\Pub\Controller\AbstractController;
use XF\Repository\AttachmentRepository;
use XF\Repository\UserAlertRepository;

/** appeals/: the player's own punishments and appeals, one appeal's page, and the list for staff. */
class Appeals extends AbstractController
{
	public const PER_PAGE = 25;

	/** A banned player's new account may still wait for confirmation, which leaves it a guest's permissions. */
	public function assertViewingPermissions($action)
	{
	}

	protected function preDispatchController($action, ParameterBag $params)
	{
		if (strtolower($action) !== 'code' && (strtolower($action) !== 'index' || $params->appeal_id))
		{
			$this->assertRegistrationRequired();
		}
	}

	public function actionIndex(ParameterBag $params)
	{
		if ($params->appeal_id)
		{
			return $this->rerouteController(__CLASS__, 'view', $params);
		}

		$visitor = $this->visitor();
		$punishments = $visitor->CraftLink ? $this->getPunishmentRepo()->findActive($visitor->CraftLink->minecraft_uuid)->fetch() : [];

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Index', 'mcn_craftlink_appeals', [
			'link' => $visitor->CraftLink,
			'punishments' => $punishments,
			// Someone who comes from a ban screen can be faster than the server that sends their ban.
			'justBanned' => $this->filter('banned', 'bool'),
			'appeals' => $visitor->user_id ? $this->getAppealRepo()->findForUser($visitor)->fetch() : [],
		]);
	}

	/** Takes the code from the ban screen, and goes on to the page that links the account. */
	public function actionCode()
	{
		$this->assertPostOnly();
		if (!$this->options()->mcnCraftlinkAppeals)
		{
			return $this->error(\XF::phrase('mcn_craftlink_appeals_off'));
		}

		/** @var AppealCodeRepository $codes */
		$codes = $this->repository('MinecraftCitiesNetwork\craftlink:AppealCodeRepository');
		$linkCode = $codes->exchange($this->filter('code', 'str'), $this->request->getIp());

		return $linkCode
			? $this->redirect($this->buildLink('craftlink/link', $linkCode))
			: $this->error(\XF::phrase('mcn_craftlink_appeal_code_wrong'));
	}

	public function actionView(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		$appeals = $this->getAppealRepo();
		$messages = $appeals->findMessages($appeal)->fetch();
		$handles = $appeal->canHandle();
		$earlier = $handles ? $appeals->findEarlier($appeal)->fetch() : null;
		$votes = $handles ? $appeals->findVotes($appeal)->fetch() : null;
		$own = $votes ? $votes->filter(fn($vote) => $vote->user_id === \XF::visitor()->user_id)->first() : null;

		/** @var UserAlertRepository $alerts */
		$alerts = $this->repository('XF:UserAlert');
		$alerts->markUserAlertsReadForContent(AppealsService::CONTENT_TYPE, $appeal->appeal_id);

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\View', 'mcn_craftlink_appeal_view', [
			'appeal' => $appeal,
			'messages' => $messages,
			'earlier' => $earlier ?: [],
			'earlierVotes' => $earlier ? $appeals->countVotes($earlier->keys()) : [],
			// Only for staff who handle it: the player never learns that there was a vote.
			'votes' => $votes ? [
				'for' => $votes->filter(fn($vote) => $vote->is_for),
				'against' => $votes->filter(fn($vote) => !$vote->is_for),
			] : null,
			'ownVote' => $own ? ($own->is_for ? 'for' : 'against') : '',
			'nextDate' => $appeal->isOwner() && $appeal->Punishment && $appeal->Punishment->getState() === 'active'
				? $appeals->nextDate($appeal->source, $appeal->source_id) : 0,
		]);
	}

	public function actionCreate()
	{
		/** @var LinkRepository $links */
		$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		$code = $links->findCode($this->filter('code', 'str'));
		/** @var Punishment|null $punishment */
		$punishment = $this->em()->find('MinecraftCitiesNetwork\craftlink:Punishment', $this->filter('punishment_id', 'uint'));
		$problem = $punishment ? $this->getAppealRepo()->problem(\XF::visitor(), $punishment, $code) : \XF::phrase('mcn_craftlink_appeal_not_yours');
		if ($problem)
		{
			return $this->error($problem);
		}
		$form = $this->getAppealForm()->current();
		if ($form)
		{
			return $this->createWithForm($punishment, $form, $code);
		}
		if ($this->isPost())
		{
			$message = $this->filterMessage();
			return $this->redirect($this->buildLink('appeals', $this->getAppeals()->open(\XF::visitor(), $punishment, $message, code: $code)));
		}

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Create', 'mcn_craftlink_appeal_create', ['punishment' => $punishment, 'code' => $code]);
	}

	protected function createWithForm(Punishment $punishment, Entity $form, ?LinkCode $code): AbstractReply
	{
		$forms = $this->getAppealForm();
		/** @var AttachmentRepository $attachments */
		$attachments = $this->repository('XF:Attachment');
		$takesFiles = $forms->takesFiles($form);
		if ($this->isPost())
		{
			$hash = $takesFiles ? $this->filter('attachment_hash', 'str') : '';
			$files = $hash === '' ? 0 : $attachments->findAttachmentsByTempHash($hash)->where('content_type', AttachmentHandler::CONTENT_TYPE)->total();
			$errors = [];
			$answers = $forms->answers($form, $this->filter('question', 'array'), $files, $errors);
			if ($errors)
			{
				return $this->error($errors);
			}
			$this->assertNotFlooding('mcn_craftlink_appeal', 30);
			return $this->redirect($this->buildLink('appeals', $this->getAppeals()->open(\XF::visitor(), $punishment, '', $answers, $hash, $code)));
		}

		$questions = $forms->questions($form);
		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Create', 'mcn_craftlink_appeal_form', [
			'punishment' => $punishment,
			'form' => $form,
			'code' => $code,
			'questions' => $questions,
			'followUps' => $forms->followUps($questions),
			'attachmentData' => $takesFiles ? $attachments->getEditorData(AttachmentHandler::CONTENT_TYPE, null, null, ['punishment_id' => $punishment->punishment_id, 'code' => $code ? $code->code : '']) : null,
		]);
	}

	public function actionReply(ParameterBag $params)
	{
		$this->assertPostOnly();
		$appeal = $this->assertAppeal($params);
		if (!$appeal->canReply())
		{
			return $this->error(\XF::phrase('mcn_craftlink_appeal_closed'));
		}
		$this->getAppeals()->reply($appeal, \XF::visitor(), $this->filterMessage());

		return $this->redirect($this->buildLink('appeals', $appeal));
	}

	/** 'vote' is what the visitor thinks, 'for' or 'against', or anything else to take their vote back. */
	public function actionVote(ParameterBag $params)
	{
		$this->assertPostOnly();
		$appeal = $this->assertAppeal($params);
		if (!$appeal->canHandle())
		{
			return $this->noPermission();
		}
		$vote = $this->filter('vote', 'str');
		$this->getAppeals()->vote($appeal, \XF::visitor(), in_array($vote, ['for', 'against'], true) ? $vote === 'for' : null);

		return $this->redirect($this->buildLink('appeals', $appeal), '');
	}

	/** Everyone's appeals, for staff. */
	public function actionManage()
	{
		if (!$this->visitor()->canHandleCraftLinkAppeals())
		{
			return $this->noPermission();
		}

		$state = $this->filter('state', 'str');
		$state = in_array($state, AppealRepository::STATES, true) ? $state : 'open';
		$params = $state === 'open' ? [] : ['state' => $state];
		$page = $this->filterPage();
		$finder = $this->getAppealRepo()->findForStaff($state);
		$total = $finder->total();
		$this->assertValidPage($page, self::PER_PAGE, $total, 'appeals/manage', null, $params);

		$appeals = $finder->limitByPage($page, self::PER_PAGE)->fetch();

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Manage', 'mcn_craftlink_appeal_manage', [
			'appeals' => $appeals,
			'votes' => $this->getAppealRepo()->countVotes($appeals->filter(fn(Appeal $appeal) => $appeal->canHandle())->keys()),
			'state' => $state,
			'states' => AppealRepository::STATES,
			'params' => $params,
			'types' => PunishmentRepository::TYPES,
			'page' => $page,
			'perPage' => self::PER_PAGE,
			'total' => $total,
		]);
	}

	public function actionAccept(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		if (!$appeal->canAccept())
		{
			return $this->noPermission();
		}
		if ($this->isPost())
		{
			$action = $this->filter('accept_by', 'str') === 'lift' ? 'lift' : 'change';
			/** @var PunishmentChangePlugin $change */
			$change = $this->plugin('MinecraftCitiesNetwork\craftlink:PunishmentChangePlugin');
			$changes = $action === 'change' ? $change->input($appeal->Punishment) : [];
			$this->getAppeals()->accept($appeal, \XF::visitor(), $action, $changes, $this->filter('message', 'str'));

			return $this->redirect($this->buildLink('appeals', $appeal), \XF::phrase('mcn_craftlink_action_asked'));
		}

		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		$problem = $actions->blocked(\XF::visitor(), $appeal->Punishment);
		if ($problem !== null)
		{
			return $this->error(\XF::phrase($problem));
		}

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Accept', 'mcn_craftlink_appeal_accept', ['appeal' => $appeal]);
	}

	public function actionDeny(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		if (!$appeal->canDeny())
		{
			return $this->noPermission();
		}
		if ($this->isPost())
		{
			$this->getAppeals()->deny($appeal, \XF::visitor(), $this->filter('message', 'str'));
			return $this->redirect($this->buildLink('appeals', $appeal));
		}

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Deny', 'mcn_craftlink_appeal_deny', ['appeal' => $appeal]);
	}

	public function actionReopen(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		if (!$appeal->canReopen())
		{
			return $this->noPermission();
		}
		if ($this->isPost())
		{
			$this->getAppeals()->reopen($appeal, \XF::visitor());
			return $this->redirect($this->buildLink('appeals', $appeal));
		}

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Reopen', 'mcn_craftlink_appeal_reopen', ['appeal' => $appeal]);
	}

	protected function visitor(): User
	{
		return \XF::visitor();
	}

	/** The message in the form. A bad one is refused before it counts towards the wait between messages. */
	protected function filterMessage(): string
	{
		$message = $this->getAppeals()->cleanMessage($this->filter('message', 'str'));
		$this->assertNotFlooding('mcn_craftlink_appeal', 30);
		return $message;
	}

	/** The same answer whether it doesn't exist or belongs to someone else. */
	protected function assertAppeal(ParameterBag $params): Appeal
	{
		/** @var Appeal|null $appeal */
		$appeal = $this->em()->find('MinecraftCitiesNetwork\craftlink:Appeal', (int) $params->appeal_id, ['User', 'Punishment']);
		if (!$appeal || !$appeal->canView())
		{
			throw $this->exception($this->notFound());
		}
		return $appeal;
	}

	public static function getActivityDetails(array $activities)
	{
		return \XF::phrase('mcn_craftlink_viewing_punishments');
	}

	protected function getAppeals(): AppealsService
	{
		return $this->service('MinecraftCitiesNetwork\craftlink:Appeals');
	}

	protected function getAppealForm(): AppealForm
	{
		return $this->service('MinecraftCitiesNetwork\craftlink:AppealForm');
	}

	protected function getAppealRepo(): AppealRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
	}

	protected function getPunishmentRepo(): PunishmentRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
	}
}
