<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\VoteRepository;
use XF\Mvc\ParameterBag;
use XF\Pub\Controller\AbstractController;

/** votes/: the players with the most votes this month, last month and altogether. */
class Votes extends AbstractController
{
	public const PER_PAGE = 50;

	protected function preDispatchController($action, ParameterBag $params)
	{
		if (!\XF::visitor()->canViewCraftLinkVotes())
		{
			throw $this->exception($this->noPermission());
		}
	}

	public function actionIndex()
	{
		$period = $this->filter('period', 'str');
		if (!in_array($period, VoteRepository::PERIODS, true))
		{
			$period = VoteRepository::PERIODS[0];
		}
		/** @var VoteRepository $votes */
		$votes = $this->repository('MinecraftCitiesNetwork\craftlink:VoteRepository');
		$page = $this->filterPage();
		$total = $votes->countVoters($period);
		$this->assertValidPage($page, self::PER_PAGE, $total, 'votes');

		$link = \XF::visitor()->CraftLink;

		return $this->view('MinecraftCitiesNetwork\craftlink:Votes\Index', 'mcn_craftlink_votes', [
			'voters' => $votes->topVoters($period, $page, self::PER_PAGE),
			'own' => $link ? $votes->standing($period, $link->minecraft_uuid) : null,
			'ownUuid' => $link ? $link->minecraft_uuid : '',
			'period' => $period,
			'periods' => VoteRepository::PERIODS,
			'page' => $page,
			'perPage' => self::PER_PAGE,
			'total' => $total,
		]);
	}

	public static function getActivityDetails(array $activities)
	{
		return \XF::phrase('mcn_craftlink_viewing_votes');
	}
}
