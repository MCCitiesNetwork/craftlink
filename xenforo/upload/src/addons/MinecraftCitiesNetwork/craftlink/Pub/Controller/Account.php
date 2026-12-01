<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\Mvc\ParameterBag;
use XF\Mvc\Reply\View;
use XF\Pub\Controller\AbstractController;

/** account/minecraft/: the member's Minecraft account, with unlinking when the forum allows it. */
class Account extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertRegistrationRequired();
	}

	public function actionIndex()
	{
		return $this->wrapView($this->view('MinecraftCitiesNetwork\craftlink:Account', 'mcn_craftlink_account', [
			'link' => $this->em()->find('MinecraftCitiesNetwork\craftlink:Link', \XF::visitor()->user_id),
			'canUnlink' => $this->canUnlink(),
		]));
	}

	public function actionUnlink()
	{
		if (!$this->canUnlink())
		{
			return $this->noPermission();
		}

		$link = $this->em()->find('MinecraftCitiesNetwork\craftlink:Link', \XF::visitor()->user_id);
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
