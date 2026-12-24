<?php

namespace MinecraftCitiesNetwork\craftlink\Admin\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\VoteRepository;
use XF\Admin\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** craftlink-votes/: the site names votes came with, and deleting every vote. */
class Votes extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertAdminPermission('rebuildCache');
	}

	public function actionIndex()
	{
		return $this->view('MinecraftCitiesNetwork\craftlink:Votes', 'mcn_craftlink_votes', [
			'sites' => $this->voteRepository()->sitesSeen(),
			'hasVotes' => $this->voteRepository()->hasVotes(),
		]);
	}

	public function actionReset()
	{
		if ($this->isPost())
		{
			$this->voteRepository()->reset();
			return $this->redirect($this->buildLink('craftlink-votes'));
		}
		return $this->view('MinecraftCitiesNetwork\craftlink:Votes\Reset', 'mcn_craftlink_votes_reset');
	}

	protected function voteRepository(): VoteRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:VoteRepository');
	}
}
