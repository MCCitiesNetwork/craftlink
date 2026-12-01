<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Admin\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\Mvc\FormAction;

/**
 * Saves the "Minecraft account" fields on the ACP user editor. Both fields empty unlinks; a new name
 * for the same account only renames it. Admin links queue a job any game server may run.
 */
class UserController extends XFCP_UserController
{
	protected function userSaveProcess(\XF\Entity\User $user)
	{
		$form = parent::userSaveProcess($user);

		if (!$user->exists() || !$this->request->exists('mcn_craftlink_uuid'))
		{
			return $form;
		}

		$rawUuid = $this->filter('mcn_craftlink_uuid', 'str');
		$rawName = $this->filter('mcn_craftlink_name', 'str');
		$unlink = $rawUuid === '' && $rawName === '';
		$uuid = MinecraftId::uuid($rawUuid);
		$name = MinecraftId::name($rawName);

		$form->validate(function (FormAction $form) use ($user, $unlink, $uuid, $name)
		{
			if ($unlink)
			{
				return;
			}
			if ($uuid === null)
			{
				$form->logError(\XF::phrase('mcn_craftlink_invalid_uuid'), 'mcn_craftlink_uuid');
				return;
			}
			if ($name === null)
			{
				$form->logError(\XF::phrase('mcn_craftlink_invalid_name'), 'mcn_craftlink_name');
				return;
			}
			/** @var LinkRepository $links */
			$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
			$other = $links->findByUuid($uuid);
			if ($other && $other->user_id !== $user->user_id)
			{
				$form->logError(\XF::phrase('mcn_craftlink_already_linked_other'), 'mcn_craftlink_uuid');
			}
		});

		$form->complete(function () use ($user, $unlink, $uuid, $name)
		{
			/** @var Linker $linker */
			$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');
			if ($unlink)
			{
				$linker->unlink($user);
			}
			else
			{
				$linker->setAccount($user, $uuid, $name);
			}
		});

		return $form;
	}
}
