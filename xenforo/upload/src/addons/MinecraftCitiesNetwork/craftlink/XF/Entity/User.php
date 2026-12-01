<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Entity;

use XF\Mvc\Entity\Structure;

/**
 * Adds the user's Minecraft link, and removes it when the user is deleted.
 *
 * @property-read \MinecraftCitiesNetwork\craftlink\Entity\Link|null $CraftLink
 */
class User extends XFCP_User
{
	public static function getStructure(Structure $structure)
	{
		$structure = parent::getStructure($structure);

		// Loaded with the user, so a page of posts doesn't run one query per poster.
		$structure->defaultWith[] = 'CraftLink';
		$structure->relations['CraftLink'] = [
			'entity' => 'MinecraftCitiesNetwork\craftlink:Link',
			'type' => self::TO_ONE,
			'conditions' => 'user_id',
			'primary' => true,
		];

		return $structure;
	}

	protected function _postDelete()
	{
		parent::_postDelete();

		// Links live in their own table, so they don't go with the user row. Unlinking frees the
		// Minecraft account and tells the game servers. A merged user is deleted the same way.
		/** @var \MinecraftCitiesNetwork\craftlink\Service\Linker $linker */
		$linker = $this->app()->service('MinecraftCitiesNetwork\craftlink:Linker');
		$linker->unlink($this);
	}
}
