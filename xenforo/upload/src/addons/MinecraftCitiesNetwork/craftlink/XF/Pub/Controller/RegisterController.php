<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Pub\Controller\Link;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\ConnectedAccount\ProviderData\AbstractProviderData;
use XF\Entity\User;
use XF\Mvc\Reply\View;
use XF\Phrase;
use XF\PrintableException;

/**
 * Links a new account to the Minecraft account whose /link code the visitor opened, and, when the
 * forum requires it, refuses registration without one. Both the form and connected-account sign-up
 * go through assertRegistrationActive, setup*Registration and finalizeRegistration, so both are covered.
 */
class RegisterController extends XFCP_RegisterController
{
	/** Set when a new member came from a ban screen, to take them to their appeals. */
	protected const APPEAL_SESSION_KEY = 'mcnCraftlinkAppeal';

	public function actionIndex()
	{
		if ($this->filter('without_minecraft', 'bool'))
		{
			$this->session()->remove(Link::SESSION_KEY);
		}
		$reply = parent::actionIndex();
		if ($reply instanceof View)
		{
			$reply->setParam('mcnCraftlinkCode', $this->pendingCode());
			$reply->setParam('mcnCraftlinkProblem', $this->codeProblemMessage());
		}
		return $reply;
	}

	public function actionComplete()
	{
		if (\XF::visitor()->user_id && $this->session()->get(self::APPEAL_SESSION_KEY))
		{
			$this->session()->remove(self::APPEAL_SESSION_KEY);
			return $this->redirect($this->buildLink('appeals', null, ['banned' => 1]), '');
		}
		return parent::actionComplete();
	}

	/**
	 * When the forum requires a /link code, shows a visitor without a usable one how to join. Someone
	 * already logged in is sent on to the forum, so they can't make a second account.
	 */
	protected function assertRegistrationActive()
	{
		parent::assertRegistrationActive();

		if (!$this->options()->mcnCraftlinkRequireLink)
		{
			return;
		}

		$redirect = $this->getDynamicRedirectIfNot($this->buildLink('register'));
		if (\XF::visitor()->user_id)
		{
			throw $this->exception($this->redirect($redirect, ''));
		}

		if (!$this->pendingCode())
		{
			$problem = $this->takeCodeProblem();
			throw $this->exception($this->view('MinecraftCitiesNetwork\craftlink:Join', 'mcn_craftlink_join', [
				'problem' => $problem ? \XF::phrase($problem) : '',
				'redirect' => $redirect,
			]));
		}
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
		$value = (string) $this->session()->get(Link::SESSION_KEY);
		$this->session()->remove(Link::SESSION_KEY);

		parent::finalizeRegistration($user);

		// An account the spam check rejected can't be used, so it mustn't hold a Minecraft account.
		if ($value !== '' && $user->user_state !== 'rejected')
		{
			/** @var Linker $linker */
			$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');
			try
			{
				$code = $this->getLinkRepo()->findCode($value);
				$linker->redeem($user, $code);
				if ($code->for_appeal)
				{
					$this->session()->set(self::APPEAL_SESSION_KEY, true);
				}
			}
			catch (PrintableException $e)
			{
				// The account exists now; a code that went bad in this instant leaves it unlinked.
				// The member can type /link again.
			}
		}
	}

	/**
	 * Stops registration before the account exists when the code went bad, each time, until the visitor
	 * chooses to go on without it. Otherwise sending the form again would make an account that isn't linked.
	 */
	protected function assertCraftlinkCode(): void
	{
		$problem = $this->codeProblemMessage();
		if ($problem)
		{
			throw $this->exception($this->error($problem));
		}
	}

	/** Why the session's code can't be used, with the way to sign up without it, or null. */
	protected function codeProblemMessage(): ?Phrase
	{
		$problem = $this->codeProblem();
		return $problem ? \XF::phrase('mcn_craftlink_register_without', [
			'problem' => \XF::phrase($problem),
			'link' => $this->buildLink('register', null, ['without_minecraft' => 1]),
		]) : null;
	}

	/** Why the session's code can't be used, if it can't. Forgets a bad code, so the visitor is told once. */
	protected function takeCodeProblem(): ?string
	{
		$problem = $this->codeProblem();
		if ($problem)
		{
			$this->session()->remove(Link::SESSION_KEY);
		}
		return $problem;
	}

	protected function codeProblem(): ?string
	{
		$value = (string) $this->session()->get(Link::SESSION_KEY);
		$links = $this->getLinkRepo();
		return $value === '' ? null : $links->codeProblem($links->findCode($value), 0);
	}

	/** The code in the session, if it can still be used. */
	protected function pendingCode(): ?LinkCode
	{
		return $this->getLinkRepo()->usableCodeForGuest((string) $this->session()->get(Link::SESSION_KEY));
	}

	protected function getLinkRepo(): LinkRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
	}
}
