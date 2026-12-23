<?php
// Tests only: boots XenForo and calls a static method with the remaining arguments.
// Usage: php call.php 'Class::method' [args...]. It prints nothing itself.
$dir = (getenv('DF') ?: dirname(__DIR__, 5)) . '/www';
// Submitting a form logs an IP address, which the command line doesn't have.
$_SERVER['REMOTE_ADDR'] ??= '127.0.0.1';
require $dir . '/src/XF.php';
XF::start($dir);
XF::setupApp('XF\Cli\App');
XF::setVisitor(XF::em()->find('XF:User', 1));
require __DIR__ . '/Dev.php';

[$class, $method] = explode('::', $argv[1]);
$class::$method(...array_slice($argv, 2));
