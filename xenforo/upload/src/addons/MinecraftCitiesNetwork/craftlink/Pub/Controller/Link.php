<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\Mvc\ParameterBag;
use XF\Pub\Controller\AbstractController;

/**
 * craftlink/link/<code>/: the page a player opens from /link. Logged-in members confirm the link;
 * visitors who aren't logged in choose to log in or sign up.
 */
class Link extends AbstractController
{
	public const SESSION_KEY = 'mcnCraftlinkCode';

	/** A guest who may not view the forum must still be able to link, and so sign up. */
	public function assertViewingPermissions($action)
	{
	}

	protected function preDispatchController($action, ParameterBag $params)
	{
		if (strtolower($action) === 'confirm')
		{
			$this->assertRegistrationRequired();
		}

		if (\XF::visitor()->user_id && !\XF::visitor()->hasPermission('mcnCraftlink', 'link'))
		{
			// An account waiting for confirmation has a guest's permissions, and may still appeal.
			$code = $this->getLinkRepo()->findCode((string) $params->code);
			if ($code && $code->for_appeal)
			{
				return;
			}

			throw $this->exception($this->noPermission());
		}
	}

	public function actionIndex(ParameterBag $params)
	{
		$other = $this->appealWithoutLinking((string) $params->code);
		if ($other)
		{
			return $other;
		}
		$code = $this->assertUsableCode($params->code);

		return $this->view('MinecraftCitiesNetwork\craftlink:Link', \XF::visitor()->user_id
			? 'mcn_craftlink_link_confirm'
			: 'mcn_craftlink_link_guest', ['code' => $code]);
	}

	/** Sign up: keeps the code in the session and opens the registration form, which links on success. */
	public function actionRegister(ParameterBag $params)
	{
		if (\XF::visitor()->user_id)
		{
			return $this->redirect($this->buildLink('craftlink/link', ['code' => $params->code]));
		}

		$code = $this->assertUsableCode($params->code);
		$this->session()->set(self::SESSION_KEY, $code->code);

		return $this->redirect($this->buildLink('register'));
	}

	public function actionConfirm(ParameterBag $params)
	{
		$this->assertPostOnly();

		/** @var Linker $linker */
		$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');
		// Checks the code again: someone may have linked this Minecraft account since the page loaded.
		$code = $this->getLinkRepo()->findCode((string) $params->code);
		$linker->redeem(\XF::visitor(), $code);
		if ($code->for_appeal)
		{
			return $this->redirect($this->buildLink('appeals', null, ['banned' => 1]), \XF::phrase('mcn_craftlink_linked_message'));
		}

		return $this->message(\XF::phrase('mcn_craftlink_linked_message'));
	}

	/**
	 * For a member who already has a Minecraft account and comes with a ban screen's code for another:
	 * that account's punishments, to appeal without linking. Null for everyone else.
	 */
	protected function appealWithoutLinking(string $codeValue)
	{
		$link = \XF::visitor()->CraftLink;
		$code = $link ? $this->getLinkRepo()->findCode($codeValue) : null;
		if (!$code || !$code->for_appeal || $code->isExpired())
		{
			return null;
		}
		if ($link->minecraft_uuid === $code->minecraft_uuid)
		{
			return $this->redirect($this->buildLink('appeals'));
		}
		if ($this->getLinkRepo()->findByUuid($code->minecraft_uuid))
		{
			return $this->error(\XF::phrase('mcn_craftlink_already_linked_other'));
		}

		/** @var PunishmentRepository $punishments */
		$punishments = $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		return $this->view('MinecraftCitiesNetwork\craftlink:Appeals\Other', 'mcn_craftlink_appeal_other', [
			'code' => $code,
			'punishments' => $punishments->findActive($code->minecraft_uuid)->fetch(),
		]);
	}

	protected function assertUsableCode($codeValue): LinkCode
	{
		$links = $this->getLinkRepo();
		$code = $links->findCode((string) $codeValue);
		$problem = $links->codeProblem($code, \XF::visitor()->user_id);
		if ($problem)
		{
			throw $this->exception($this->error(\XF::phrase($problem)));
		}

		return $code;
	}

	protected function getLinkRepo(): LinkRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
	}
}
