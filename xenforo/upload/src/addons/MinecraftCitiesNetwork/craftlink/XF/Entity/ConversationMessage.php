<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Entity;

use XF\Mvc\Entity\Structure;

/** Loads each poster's Minecraft link with the messages, so a page shows names and heads without a query per poster. */
class ConversationMessage extends XFCP_ConversationMessage
{
	public static function getStructure(Structure $structure)
	{
		$structure = parent::getStructure($structure);
		$structure->withAliases['full'][] = 'User.CraftLink';
		return $structure;
	}
}
