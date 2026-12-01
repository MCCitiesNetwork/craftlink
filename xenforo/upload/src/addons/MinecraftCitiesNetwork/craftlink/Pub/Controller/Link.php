<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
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

	protected function preDispatchController($action, ParameterBag $params)
	{
		if (strtolower($action) === 'confirm')
		{
			$this->assertRegistrationRequired();
		}

		if (\XF::visitor()->user_id && !\XF::visitor()->hasPermission('mcnCraftlink', 'link'))
		{
			throw $this->exception($this->noPermission());
		}
	}

	public function actionIndex(ParameterBag $params)
	{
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
		$linker->redeem(\XF::visitor(), $this->getLinkRepo()->findCode((string) $params->code));

		return $this->message(\XF::phrase('mcn_craftlink_linked_message'));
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
