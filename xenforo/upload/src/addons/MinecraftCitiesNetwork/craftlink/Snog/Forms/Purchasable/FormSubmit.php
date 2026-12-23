<?php

namespace MinecraftCitiesNetwork\craftlink\Snog\Forms\Purchasable;

use Snog\Forms\Entity\SubmitPurchase;
use XF\Entity\Thread;

/**
 * Submits a paid form when its payment arrives. Nobody is logged in then, so the linked name can't be
 * recognised, and checking it again could turn away a member who has paid.
 */
class FormSubmit extends XFCP_FormSubmit
{
	protected function setupFormSubmitter(SubmitPurchase $submitPurchase, ?Thread $replyThread = null)
	{
		$submitter = parent::setupFormSubmitter($submitPurchase, $replyThread);
		$submitter->skipCraftLinkChecks();

		return $submitter;
	}
}
