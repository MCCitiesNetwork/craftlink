<?php

namespace MinecraftCitiesNetwork\craftlink\Helper;

/**
 * Builds a Minecraft head image address from the "Minecraft head images" option. Of the built-in
 * services, a Bedrock player's head always comes from mc-heads.net, the one that reads Floodgate
 * UUIDs: Crafatar and Minotar only know Java accounts and would show a default skin. A custom
 * address is used for everyone.
 */
class MinecraftHead
{
	public const PATTERNS = [
		'mcheads' => 'https://mc-heads.net/avatar/{uuid}/{size}',
		'crafatar' => 'https://crafatar.com/avatars/{uuid}?size={size}&overlay',
		'minotar' => 'https://minotar.net/helm/{uuid}/{size}.png',
	];

	/**
	 * @param int $size the displayed size in pixels; the image is requested at twice that for sharp
	 *                  high-density screens
	 */
	public static function url(string $uuid, int $size): string
	{
		$options = \XF::options();
		$source = (string) $options->mcnCraftlinkHeadSource;
		$custom = trim((string) $options->mcnCraftlinkHeadCustom);
		if ($source === 'custom' && $custom !== '')
		{
			// The admin's own address, Bedrock players included: it may be self-hosted on purpose.
			$pattern = $custom;
		}
		else
		{
			$pattern = self::PATTERNS[MinecraftId::isBedrock($uuid) ? 'mcheads' : $source] ?? self::PATTERNS['mcheads'];
		}

		return strtr($pattern, [
			'{uuid}' => str_replace('-', '', $uuid),
			'{uuid_dashed}' => $uuid,
			'{size}' => (string) ($size * 2),
		]);
	}
}
