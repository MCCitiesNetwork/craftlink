<?php

namespace MinecraftCitiesNetwork\craftlink\Attachment;

use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Service\AppealForm;
use XF\Attachment\AbstractHandler;
use XF\Entity\Attachment;
use XF\Mvc\Entity\Entity;
use XF\Repository\AttachmentRepository;

/** Files sent with an appeal's form. They are only ever added while the appeal is being written. */
class AppealMessage extends AbstractHandler
{
	public const CONTENT_TYPE = 'mcn_craftlink_message';

	public function getContainerWith()
	{
		return ['Appeal'];
	}

	public function canView(Attachment $attachment, Entity $container, &$error = null)
	{
		return $container->Appeal && $container->Appeal->canView($error);
	}

	/** Whether the visitor could send the appeal now, with a form that asks for files. */
	public function canManageAttachments(array $context, &$error = null)
	{
		$punishment = \XF::em()->find('MinecraftCitiesNetwork\craftlink:Punishment', (int) ($context['punishment_id'] ?? 0));
		/** @var AppealRepository $appeals */
		$appeals = \XF::repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
		/** @var LinkRepository $links */
		$links = \XF::repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		/** @var AppealForm $forms */
		$forms = \XF::service('MinecraftCitiesNetwork\craftlink:AppealForm');
		$form = $forms->current();
		return $punishment && $form && $forms->takesFiles($form) && $appeals->problem(\XF::visitor(), $punishment, $links->findCode((string) ($context['code'] ?? ''))) === null;
	}

	public function onAttachmentDelete(Attachment $attachment, ?Entity $container = null)
	{
		if ($container && $container->attach_count)
		{
			$container->fastUpdate('attach_count', $container->attach_count - 1);
		}
	}

	public function getConstraints(array $context)
	{
		return \XF::repository(AttachmentRepository::class)->getDefaultAttachmentConstraints();
	}

	/** Never a stored message, so that nobody can change its files through an upload page. */
	public function getContainerIdFromContext(array $context)
	{
		return null;
	}

	public function getContext(?Entity $entity = null, array $extraContext = [])
	{
		return $extraContext;
	}

	public function getContainerLink(Entity $container, array $extraParams = [])
	{
		return \XF::app()->router('public')->buildLink('appeals', $container->Appeal, $extraParams);
	}
}
