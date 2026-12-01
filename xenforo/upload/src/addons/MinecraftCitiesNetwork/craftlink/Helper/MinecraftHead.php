<?php

namespace MinecraftCitiesNetwork\craftlink\Helper;

/** Builds a Minecraft head image address from the "Minecraft head images" option. */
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
		$pattern = self::PATTERNS[$source] ?? null;
		if ($source === 'custom' && trim((string) $options->mcnCraftlinkHeadCustom) !== '')
		{
			$pattern = trim((string) $options->mcnCraftlinkHeadCustom);
		}
		$pattern = $pattern ?? self::PATTERNS['mcheads'];

		return strtr($pattern, [
			'{uuid}' => str_replace('-', '', $uuid),
			'{uuid_dashed}' => $uuid,
			'{size}' => (string) ($size * 2),
		]);
	}
}
