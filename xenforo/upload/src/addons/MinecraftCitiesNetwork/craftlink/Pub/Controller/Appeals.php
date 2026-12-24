<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage as AttachmentHandler;
use MinecraftCitiesNetwork\craftlink\Entity\Appeal;
use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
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

/** appeals/: the player's own punishments and appeals, and one appeal's page. */
class Appeals extends AbstractController
{
	/** A banned player's new account may still wait for confirmation, which leaves it a guest's permissions. */
	public function assertViewingPermissions($action)
	{
	}

	protected function preDispatchController($action, ParameterBag $params)
	{
		if (strtolower($action) !== 'index' || $params->appeal_id)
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

		/** @var User $visitor */
		$visitor = \XF::visitor();
		$punishments = $visitor->CraftLink ? $this->getPunishmentRepo()->findActive($visitor->CraftLink->minecraft_uuid)->fetch() : [];

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Index', 'mcn_craftlink_appeals', [
			'link' => $visitor->CraftLink,
			'punishments' => $punishments,
			'appeals' => $visitor->user_id ? $this->getAppealRepo()->findForUser($visitor)->fetch() : [],
		]);
	}

	public function actionView(ParameterBag $params)
	{
		$appeal = $this->assertAppeal($params);
		$messages = $this->getAppealRepo()->findMessages($appeal)->fetch();

		/** @var UserAlertRepository $alerts */
		$alerts = $this->repository('XF:UserAlert');
		$alerts->markUserAlertsReadForContent(AppealsService::CONTENT_TYPE, $appeal->appeal_id);

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\View', 'mcn_craftlink_appeal_view', [
			'appeal' => $appeal,
			'messages' => $messages,
			'nextDate' => $appeal->isOwner() && $appeal->Punishment && $appeal->Punishment->getState() === 'active'
				? $this->getAppealRepo()->nextDate($appeal->source, $appeal->source_id) : 0,
		]);
	}

	public function actionCreate()
	{
		/** @var Punishment|null $punishment */
		$punishment = $this->em()->find('MinecraftCitiesNetwork\craftlink:Punishment', $this->filter('punishment_id', 'uint'));
		$problem = $punishment ? $this->getAppealRepo()->problem(\XF::visitor(), $punishment) : \XF::phrase('mcn_craftlink_appeal_not_yours');
		if ($problem)
		{
			return $this->error($problem);
		}
		$form = $this->getAppealForm()->current();
		if ($form)
		{
			return $this->createWithForm($punishment, $form);
		}
		if ($this->isPost())
		{
			$message = $this->filterMessage();
			return $this->redirect($this->buildLink('appeals', $this->getAppeals()->open(\XF::visitor(), $punishment, $message)));
		}

		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Create', 'mcn_craftlink_appeal_create', ['punishment' => $punishment]);
	}

	protected function createWithForm(Punishment $punishment, Entity $form): AbstractReply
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
			return $this->redirect($this->buildLink('appeals', $this->getAppeals()->open(\XF::visitor(), $punishment, '', $answers, $hash)));
		}

		$questions = $forms->questions($form);
		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Create', 'mcn_craftlink_appeal_form', [
			'punishment' => $punishment,
			'form' => $form,
			'questions' => $questions,
			'followUps' => $forms->followUps($questions),
			'attachmentData' => $takesFiles ? $attachments->getEditorData(AttachmentHandler::CONTENT_TYPE, null, null, ['punishment_id' => $punishment->punishment_id]) : null,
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
