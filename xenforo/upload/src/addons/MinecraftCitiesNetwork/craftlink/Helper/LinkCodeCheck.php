<?php

namespace MinecraftCitiesNetwork\craftlink\Helper;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;

/** The checks the link page and registration share before a link code is used. */
class LinkCodeCheck
{
	public static function find(string $code): ?LinkCode
	{
		return $code === '' ? null : \XF::em()->find('MinecraftCitiesNetwork\craftlink:LinkCode', $code);
	}

	/**
	 * Why the code can't be used, as a phrase name, or null when it can.
	 *
	 * @param int $userId the visitor, or 0 for someone not logged in or not registered yet
	 */
	public static function problem(?LinkCode $code, int $userId): ?string
	{
		if (!$code || $code->isExpired())
		{
			return 'mcn_craftlink_code_invalid';
		}
		if ($userId && \XF::em()->find('MinecraftCitiesNetwork\craftlink:Link', $userId))
		{
			return 'mcn_craftlink_already_linked_you';
		}
		if (\XF::em()->findOne('MinecraftCitiesNetwork\craftlink:Link', ['minecraft_uuid' => $code->minecraft_uuid]))
		{
			return 'mcn_craftlink_already_linked_other';
		}
		return null;
	}
}
