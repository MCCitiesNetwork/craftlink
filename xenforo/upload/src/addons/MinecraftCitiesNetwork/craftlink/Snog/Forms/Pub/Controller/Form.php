<?php

namespace MinecraftCitiesNetwork\craftlink\Snog\Forms\Pub\Controller;

use Snog\Forms\Entity\Form as FormEntity;
use XF\Entity\Thread;

/** Puts back the real Minecraft name if a member sent another one: a read-only box doesn't stop that. */
class Form extends XFCP_Form
{
	protected function setupFormSubmitter(FormEntity $form, ?Thread $replyThread = null)
	{
		$answers = $this->filter('question', 'array');
		foreach ($form->Questions as $question)
		{
			if ($question->isCraftLinkLocked())
			{
				$answers[$question->questionid] = $question->getDefaultAnswer();
			}
		}
		// Changed in the request itself, because a paid form reads the answers from it again.
		$this->request->set('question', $answers);

		return parent::setupFormSubmitter($form, $replyThread);
	}
}
