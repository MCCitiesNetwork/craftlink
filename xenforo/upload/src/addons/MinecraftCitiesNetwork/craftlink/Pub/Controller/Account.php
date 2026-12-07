<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\Mvc\ParameterBag;
use XF\Mvc\Reply\View;
use XF\Pub\Controller\AbstractController;

/** account/minecraft/: the member's Minecraft account, with resyncing its groups, and unlinking when the forum allows it. */
class Account extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertRegistrationRequired();
	}

	public function actionIndex()
	{
		return $this->wrapView($this->view('MinecraftCitiesNetwork\craftlink:Account', 'mcn_craftlink_account', [
			'link' => \XF::visitor()->CraftLink,
			'canUnlink' => $this->canUnlink(),
		]));
	}

	public function actionUnlink()
	{
		if (!$this->canUnlink())
		{
			return $this->noPermission();
		}

		$link = \XF::visitor()->CraftLink;
		if (!$link)
		{
			return $this->redirect($this->buildLink('account/minecraft'));
		}

		if (!$this->isPost())
		{
			return $this->wrapView($this->view('MinecraftCitiesNetwork\craftlink:Account\Unlink', 'mcn_craftlink_unlink', [
				'link' => $link,
			]));
		}

		/** @var Linker $linker */
		$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');
		$linker->unlink(\XF::visitor());

		return $this->redirect($this->buildLink('account/minecraft'));
	}

	/** Asks the game servers to report the member's groups again. Once a minute at most. */
	public function actionResync()
	{
		$this->assertPostOnly();

		$link = \XF::visitor()->CraftLink;
		if (!$link)
		{
			return $this->redirect($this->buildLink('account/minecraft'));
		}

		$this->assertNotFlooding('mcnCraftlinkResync', 60);

		/** @var JobRepository $jobs */
		$jobs = $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
		$jobs->queueResync($link->minecraft_uuid, $link->minecraft_name);

		return $this->redirect($this->buildLink('account/minecraft'), \XF::phrase('mcn_craftlink_resync_queued'));
	}

	protected function canUnlink(): bool
	{
		return (bool) $this->options()->mcnCraftlinkAllowUnlink;
	}

	protected function wrapView(View $view): View
	{
		$view->setParam('pageSelected', 'mcn_craftlink_minecraft');
		return $view;
	}
}
