<?php
// Creates this add-on's test users and API keys, if missing. The forum is five folders up.
$dir = (getenv('DF') ?: dirname(__DIR__, 5)) . '/www';
require $dir . '/src/XF.php';
XF::start($dir);
XF::setupApp('XF\Cli\App');
XF::setVisitor(XF::em()->find('XF:User', 1));

foreach (['cl_player', 'cl_other'] as $name)
{
	if (!XF::em()->findOne('XF:User', ['username' => $name]))
	{
		$user = XF::repository('XF:User')->setupBaseUser();
		$user->username = $name;
		$user->email = $name . '@example.test';
		$user->user_group_id = 2;
		$user->user_state = 'valid';
		$user->Auth->setPassword('devforum-local');
		$user->save();
	}
}

$keys = ['CraftLink test A' => ['craftlink:server'], 'CraftLink test B' => ['craftlink:server'], 'CraftLink test no scope' => []];
foreach ($keys as $title => $scopes)
{
	if (XF::em()->findOne('XF:ApiKey', ['title' => $title]))
	{
		continue;
	}
	$manager = XF::service('XF:ApiKey\Manager', XF::em()->create('XF:ApiKey'));
	$manager->setTitle($title);
	$manager->setKeyType('guest');
	$manager->setScopes(false, $scopes);
	$manager->save();
}
