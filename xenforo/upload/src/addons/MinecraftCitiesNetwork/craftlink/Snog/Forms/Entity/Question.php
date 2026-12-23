<?php

namespace MinecraftCitiesNetwork\craftlink\Snog\Forms\Entity;

use XF\Entity\User;

/**
 * Adds the {minecraft_name} tag to a single-line text question's default answer. It becomes the
 * member's linked Minecraft name, which they can't change. Without one, the member types an answer.
 */
class Question extends XFCP_Question
{
	private const NAME_TAG = '{minecraft_name}';

	private bool $skipCraftLinkChecks = false;

	public function getDefaultAnswer(?User $user = null)
	{
		if (!$this->hasCraftLinkNameTag())
		{
			return parent::getDefaultAnswer($user);
		}

		// Without a name, any text around the tag would only be in the way of typing an answer.
		$name = $this->getCraftLinkName($user);
		return $name === '' ? '' : str_replace(self::NAME_TAG, $name, parent::getDefaultAnswer($user));
	}

	/**
	 * A linked name is accepted whatever the question's own length and pattern rules say. The member
	 * can't change it, so a rule it breaks (a Bedrock name's leading dot, say) would shut them out.
	 */
	public function getAnswerErrors($answer, $conditionalAnswer = '')
	{
		return $this->skipCraftLinkChecks || $this->isCraftLinkLocked()
			? []
			: parent::getAnswerErrors($answer, $conditionalAnswer);
	}

	/** For a paid form: its answers were checked before the payment, when the member was there. */
	public function skipCraftLinkChecks(): void
	{
		$this->skipCraftLinkChecks = true;
	}

	/** Whether the answer is fixed to the member's linked Minecraft name. */
	public function isCraftLinkLocked(?User $user = null): bool
	{
		return $this->hasCraftLinkNameTag() && $this->getCraftLinkName($user) !== '';
	}

	public function hasCraftLinkNameTag(): bool
	{
		// Advanced Forms fills in tags only for this question type.
		return $this->type === 'text' && str_contains($this->defanswer, self::NAME_TAG);
	}

	/** Empty for guests, unlinked members, and imported links whose name isn't known yet. */
	private function getCraftLinkName(?User $user): string
	{
		$user = $user ?: \XF::visitor();

		return $user->user_id && $user->CraftLink ? $user->CraftLink->minecraft_name : '';
	}
}
