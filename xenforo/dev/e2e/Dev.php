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
		echo json_encode(\XF::registry()->get(\MinecraftCitiesNetwork\craftlink\Service\LinkImporter::REPORT_KEY));
	}

	/** Prints the id of the forum group with this title, creating it if missing. */
	public static function makeGroup(string $title): void
	{
		$group = \XF::em()->findOne('XF:UserGroup', ['title' => $title]);
		if (!$group)
		{
			$group = \XF::em()->create('XF:UserGroup');
			$group->title = $title;
			$group->user_title = '';
			$group->save();
		}
		echo $group->user_group_id;
	}

	/** Unlinks a user the way the account page does. */
	public static function unlink(string $name): void
	{
		$user = \XF::em()->findOne('XF:User', ['username' => $name]);
		\XF::service('MinecraftCitiesNetwork\craftlink:Linker')->unlink($user);
	}

	/** Posts a thread as the user in the first forum and prints its id. */
	public static function makeThread(string $name, string $title): void
	{
		$user = \XF::em()->findOne('XF:User', ['username' => $name]);
		$forum = \XF::finder('XF:Forum')->order('node_id')->fetchOne();
		\XF::asVisitor($user, function () use ($forum, $title)
		{
			$creator = \XF::service('XF:Thread\\Creator', $forum);
			$creator->setContent($title, 'Testing the Minecraft name and head.');
			$creator->setIsAutomated();
			$thread = $creator->save();
			echo $thread->thread_id;
		});
	}

	public static function deleteThread(string $threadId): void
	{
		$thread = \XF::em()->find('XF:Thread', (int) $threadId);
		if ($thread)
		{
			$thread->delete();
		}
	}

	/** Puts a CraftLink server status widget in the forum list sidebar, if missing. */
	public static function makeStatusWidget(): void
	{
		if (\XF::em()->findOne('XF:Widget', ['widget_key' => 'mcn_craftlink_test_status']))
		{
			return;
		}
		$widget = \XF::em()->create('XF:Widget');
		$widget->widget_key = 'mcn_craftlink_test_status';
		$widget->definition_id = 'mcn_craftlink_status';
		$widget->positions = ['forum_list_sidebar' => 5];
		$widget->options = [];
		$widget->save();
	}

	public static function deleteStatusWidget(): void
	{
		$widget = \XF::em()->findOne('XF:Widget', ['widget_key' => 'mcn_craftlink_test_status']);
		if ($widget)
		{
			$widget->delete();
		}
	}
}
