<?php

namespace MinecraftCitiesNetwork\craftlink\Helper;

/** Checks and normalises Minecraft UUIDs and names. */
class MinecraftId
{
	/** A UUID with or without hyphens, in any case. Returns it lower case with hyphens, or null. */
	public static function uuid(string $value): ?string
	{
		$hex = strtolower(str_replace('-', '', trim($value)));
		if (!preg_match('/^[0-9a-f]{32}$/', $hex))
		{
			return null;
		}

		return substr($hex, 0, 8) . '-' . substr($hex, 8, 4) . '-' . substr($hex, 12, 4) . '-'
			. substr($hex, 16, 4) . '-' . substr($hex, 20);
	}

	/**
	 * 1-16 letters, digits and underscores, with one optional leading Floodgate prefix
	 * (".", "*" or "-") for Bedrock players. Returns the name, or null.
	 */
	public static function name(string $value): ?string
	{
		return preg_match('/^[.*\-]?[A-Za-z0-9_]{1,16}$/', $value) ? $value : null;
	}
}
