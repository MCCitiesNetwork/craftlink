<?php

namespace MinecraftCitiesNetwork\craftlink\Snog\Forms\Service\Form;

/** Lets a paid form through without checking its Minecraft name again. */
class Submit extends XFCP_Submit
{
	public function skipCraftLinkChecks(): void
	{
		foreach ($this->questions as $question)
		{
			if ($question->hasCraftLinkNameTag())
			{
				$question->skipCraftLinkChecks();
			}
		}
	}
}
