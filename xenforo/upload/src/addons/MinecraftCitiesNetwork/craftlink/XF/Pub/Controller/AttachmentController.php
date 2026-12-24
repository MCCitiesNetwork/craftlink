<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Attachment\AppealMessage;
use XF\Mvc\ParameterBag;

/** Files in appeals: open to the same people as the appeal, even on a forum they can't otherwise view. */
class AttachmentController extends XFCP_AttachmentController
{
	private bool $isForAppeal = false;

	protected function preDispatchType($action, ParameterBag $params)
	{
		$attachment = $params->attachment_id ? $this->em()->find('XF:Attachment', $params->attachment_id) : null;
		$isUpload = stripos($action, 'upload') === 0;
		$type = $attachment && !$isUpload ? $attachment->content_type : $this->filter('type', 'str');
		$this->isForAppeal = $type === AppealMessage::CONTENT_TYPE;

		parent::preDispatchType($action, $params);

		// Advanced Forms has an upload address of its own, which doesn't ask who may upload.
		if ($this->isForAppeal && ($isUpload || !$attachment))
		{
			$handler = $this->repository('XF:Attachment')->getAttachmentHandler(AppealMessage::CONTENT_TYPE);
			if (!$handler->canManageAttachments($this->filter('context', 'array-str'), $error))
			{
				throw $this->exception($this->noPermission($error));
			}
		}
	}

	public function assertViewingPermissions($action)
	{
		if (!$this->isForAppeal)
		{
			parent::assertViewingPermissions($action);
		}
	}
}
