<?php

namespace MinecraftCitiesNetwork\craftlink;

/**
 * Helpers the test scripts call through call.php. This file lives outside the add-on folder,
 * so it never ships in the zip.
 */
class Dev
{
	public static function setOption(string $name, string $value): void
	{
		\XF::repository('XF:Option')->updateOption($name, $value);
	}
}
