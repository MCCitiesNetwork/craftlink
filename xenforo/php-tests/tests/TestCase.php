<?php

namespace Tests;

/**
 * Boots the local test forum in-process, with only CraftLink's class extensions and listeners loaded.
 * Compare with vendor/hampel/xenforo-test-framework/tests/TestCase.php after each framework upgrade.
 */
abstract class TestCase extends \Hampel\Testing\TestCase
{
	// From xenforo/php-tests to the forum: craftlink sits in xenforo-dev/addons, next to www.
	protected $rootDir = '../../../../www';

	protected $addonsToLoad = ['MinecraftCitiesNetwork/craftlink'];
}
