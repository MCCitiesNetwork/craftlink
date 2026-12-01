<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Admin\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\Mvc\FormAction;

/**
 * Saves the "Minecraft account" fields on the ACP user editor. Both fields empty unlinks.
 * Admin links queue a job any game server may run.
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

		$rawUuid = trim($this->filter('mcn_craftlink_uuid', 'str'));
		$rawName = trim($this->filter('mcn_craftlink_name', 'str'));
		$uuid = $rawUuid === '' ? '' : MinecraftId::uuid($rawUuid);
		$name = $rawName === '' ? '' : MinecraftId::name($rawName);

		$form->validate(function (FormAction $form) use ($user, $rawUuid, $rawName, $uuid, $name)
		{
			if ($rawUuid === '' && $rawName === '')
			{
				return;
			}
			if ($uuid === null || $uuid === '')
			{
				$form->logError(\XF::phrase('mcn_craftlink_invalid_uuid'), 'mcn_craftlink_uuid');
				return;
			}
			if ($name === null || $name === '')
			{
				$form->logError(\XF::phrase('mcn_craftlink_invalid_name'), 'mcn_craftlink_name');
				return;
			}
			$other = $this->em()->findOne('MinecraftCitiesNetwork\craftlink:Link', ['minecraft_uuid' => $uuid]);
			if ($other && $other->user_id !== $user->user_id)
			{
				$form->logError(\XF::phrase('mcn_craftlink_already_linked_other'), 'mcn_craftlink_uuid');
			}
		});

		$form->complete(function () use ($user, $uuid, $name)
		{
			$current = $this->em()->find('MinecraftCitiesNetwork\craftlink:Link', $user->user_id);
			/** @var Linker $linker */
			$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');

			if ($uuid === '')
			{
				if ($current)
				{
					$linker->unlink($user);
				}
				return;
			}
			if ($current && $current->minecraft_uuid === $uuid && $current->minecraft_name === $name)
			{
				return;
			}
			if ($current)
			{
				$linker->unlink($user);
			}
			$linker->link($user, $uuid, $name, 0);
		});

		return $form;
	}
}
