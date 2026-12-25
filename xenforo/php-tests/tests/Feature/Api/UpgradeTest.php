<?php

namespace Tests\Feature\Api;

use Hampel\Testing\Concerns\UsesDatabaseTransactions;
use Tests\TestCase;

/** Between uploading a new version and installing it, the tables can be older than the code. */
class UpgradeTest extends TestCase
{
	use UsesDatabaseTransactions;

	private const ID = 'MinecraftCitiesNetwork/craftlink';

	private function installedVersion(int $version): void
	{
		$this->swap('addon.cache', [self::ID => $version] + \XF::app()->container('addon.cache'));
	}

	public function test_game_servers_are_told_to_wait_until_the_upgrade_is_done(): void
	{
		$this->queueJob('linked');
		$this->actingAsServer();
		$current = \XF::app()->container('addon.cache')[self::ID];

		$this->installedVersion($current - 1);
		foreach (['GET handshake', 'POST jobs/claim', 'POST votes/batch'] AS $call)
		{
			[$method, $path] = explode(' ', $call);
			$this->assertApiError($this->api($method, $path), 503, 'craftlink_upgrading');
		}
		$this->assertSame(0, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE claimed_by <> 0'));

		$this->installedVersion($current);
		$this->apiBody($this->api('GET', 'handshake'));
	}
}
