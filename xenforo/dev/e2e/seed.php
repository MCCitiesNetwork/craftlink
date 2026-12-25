<?php
// Creates this add-on's test users and API keys, if missing. The forum is five folders up.
$dir = (getenv('DF') ?: dirname(__DIR__, 5)) . '/www';
require $dir . '/src/XF.php';
XF::start($dir);
XF::setupApp('XF\Cli\App');
XF::setVisitor(XF::em()->find('XF:User', 1));
require __DIR__ . '/Dev.php';

foreach (['cl_player', 'cl_other'] as $name)
{
	\MinecraftCitiesNetwork\craftlink\Dev::makeUser($name);
}

$keys = ['CraftLink test A' => ['craftlink:server'], 'CraftLink test B' => ['craftlink:server'], 'CraftLink test no scope' => [],
	'CraftLink test bot' => ['craftlink:appeals'], 'CraftLink test deciding bot' => ['craftlink:appeals', 'craftlink:appeals_decide']];
foreach ($keys as $title => $scopes)
{
	if (XF::em()->findOne('XF:ApiKey', ['title' => $title]))
	{
		continue;
	}
	$manager = XF::service('XF:ApiKey\Manager', XF::em()->create('XF:ApiKey'));
	$manager->setTitle($title);
	// A bot reads and votes as different members, which only a super user key can.
	$manager->setKeyType(str_ends_with($title, 'bot') ? 'super' : 'guest');
	$manager->setScopes(false, $scopes);
	$manager->save();
}
