<?php

namespace MinecraftCitiesNetwork\craftlink\Widget;

use MinecraftCitiesNetwork\craftlink\Repository\VoteRepository;
use XF\Http\Request;
use XF\Widget\AbstractWidget;

/** This month's players with the most votes. */
class TopVoters extends AbstractWidget
{
	protected $defaultOptions = [
		'limit' => 5,
	];

	public function render()
	{
		$visitor = \XF::visitor();
		if (!$visitor->hasCraftLinkVotesPage())
		{
			return '';
		}
		/** @var VoteRepository $votes */
		$votes = $this->repository('MinecraftCitiesNetwork\craftlink:VoteRepository');

		return $this->renderer('mcn_craftlink_widget_top_voters', [
			'voters' => $votes->topVoters('month', 1, max(1, (int) $this->options['limit']), 24),
		]);
	}

	public function verifyOptions(Request $request, array &$options, &$error = null)
	{
		$options = $request->filter(['limit' => 'uint']);
		$options['limit'] = min(50, max(1, $options['limit']));
		return true;
	}
}
