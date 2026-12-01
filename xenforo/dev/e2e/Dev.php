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

	/** Creates a valid member with the test password, if missing. */
	public static function makeUser(string $name): void
	{
		if (\XF::em()->findOne('XF:User', ['username' => $name]))
		{
			return;
		}
		$user = \XF::repository('XF:User')->setupBaseUser();
		$user->username = $name;
		$user->email = $name . '@example.test';
		$user->user_group_id = 2;
		$user->user_state = 'valid';
		$user->Auth->setPassword('devforum-local');
		$user->save();
	}

	public static function deleteUser(string $name): void
	{
		$user = \XF::em()->findOne('XF:User', ['username' => $name]);
		if ($user)
		{
			$user->delete();
		}
	}

	public static function importReport(): void
	{
		echo json_encode(\XF::registry()->get('mcnCraftlinkImport'));
	}
}
