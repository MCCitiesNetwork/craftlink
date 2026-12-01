<?php
$dir = (getenv('DF') ?: dirname(__DIR__, 5)) . '/www';
require $dir . '/src/XF.php';
XF::start($dir);
$app = XF::setupApp('XF\Cli\App');
foreach (XF::finder('XF:PermissionCombination')->fetch() as $c) { $app->permissionBuilder()->rebuildCombination($c); }
