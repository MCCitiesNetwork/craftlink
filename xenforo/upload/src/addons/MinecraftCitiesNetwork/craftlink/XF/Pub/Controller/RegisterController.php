<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Helper\LinkCodeCheck;
use MinecraftCitiesNetwork\craftlink\Pub\Controller\Link;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\ConnectedAccount\ProviderData\AbstractProviderData;
use XF\Entity\User;
use XF\Mvc\Reply\View;

/**
 * Links a new account to the Minecraft account whose /link code the visitor opened, and, when the
 * forum requires it, refuses registration without one. Both the form and connected-account sign-up
 * go through setup*Registration and finalizeRegistration, so both are covered.
 */
class RegisterController extends XFCP_RegisterController
{
	public function actionIndex()
	{
		if (!\XF::visitor()->user_id && !$this->pendingCode() && $this->options()->mcnCraftlinkRequireLink)
		{
			return $this->message(\XF::phrase('mcn_craftlink_register_needs_link'));
		}

		$reply = parent::actionIndex();
		if ($reply instanceof View)
		{
			$reply->setParam('mcnCraftlinkCode', $this->pendingCode());
		}
		return $reply;
	}

	protected function setupRegistration(array $input)
	{
		$this->assertCraftlinkCode();
		return parent::setupRegistration($input);
	}

	protected function setupConnectedRegistration(array $input, AbstractProviderData $providerData)
	{
		$this->assertCraftlinkCode();
		return parent::setupConnectedRegistration($input, $providerData);
	}

	protected function finalizeRegistration(User $user)
	{
		$code = $this->pendingCode();
		$this->session()->remove(Link::SESSION_KEY);

		parent::finalizeRegistration($user);

		if ($code && !LinkCodeCheck::problem($code, $user->user_id))
		{
			$db = $this->app()->db();
			$db->beginTransaction();
			/** @var Linker $linker */
			$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');
			$linker->link($user, $code->minecraft_uuid, $code->minecraft_name, $code->api_key_id);
			$code->delete(true, false);
			$db->commit();
		}
	}

	/** Stops registration before the account exists when the code went bad, or is missing but required. */
	protected function assertCraftlinkCode(): void
	{
		$value = (string) $this->session()->get(Link::SESSION_KEY);
		if ($value !== '')
		{
			$problem = LinkCodeCheck::problem(LinkCodeCheck::find($value), 0);
			if ($problem)
			{
				$this->session()->remove(Link::SESSION_KEY);
				throw $this->exception($this->error(\XF::phrase($problem)));
			}
		}
		else if ($this->options()->mcnCraftlinkRequireLink)
		{
			throw $this->exception($this->error(\XF::phrase('mcn_craftlink_register_needs_link')));
		}
	}

	/** The code in the session, if it can still be used. */
	protected function pendingCode(): ?LinkCode
	{
		$code = LinkCodeCheck::find((string) $this->session()->get(Link::SESSION_KEY));
		return LinkCodeCheck::problem($code, 0) ? null : $code;
	}
}
