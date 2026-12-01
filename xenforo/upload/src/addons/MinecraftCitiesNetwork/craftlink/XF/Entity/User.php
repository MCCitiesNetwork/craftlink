<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Entity;

use XF\Mvc\Entity\Structure;

/**
 * Adds the user's Minecraft link.
 *
 * @property-read \MinecraftCitiesNetwork\craftlink\Entity\Link|null $CraftLink
 */
class User extends XFCP_User
{
	public static function getStructure(Structure $structure)
	{
		$structure = parent::getStructure($structure);

		$structure->relations['CraftLink'] = [
			'entity' => 'MinecraftCitiesNetwork\craftlink:Link',
			'type' => self::TO_ONE,
			'conditions' => 'user_id',
			'primary' => true,
		];

		return $structure;
	}
}
