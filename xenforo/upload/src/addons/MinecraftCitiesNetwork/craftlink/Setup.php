<?php

namespace MinecraftCitiesNetwork\craftlink;

use XF\AddOn\AbstractSetup;
use XF\AddOn\StepRunnerInstallTrait;
use XF\AddOn\StepRunnerUninstallTrait;
use XF\AddOn\StepRunnerUpgradeTrait;
use XF\Db\Schema\Create;

class Setup extends AbstractSetup
{
	use StepRunnerInstallTrait;
	use StepRunnerUpgradeTrait;
	use StepRunnerUninstallTrait;

	public function installStep1()
	{
		$sm = $this->schemaManager();

		// One row per linked forum account. Each Minecraft account links to at most one forum account.
		$sm->createTable('xf_mcn_craftlink_link', function (Create $table)
		{
			$table->addColumn('user_id', 'int');
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			// 17: up to 16 characters plus an optional Floodgate prefix
			$table->addColumn('minecraft_name', 'varchar', 17);
			$table->addColumn('link_date', 'int');
			$table->addPrimaryKey('user_id');
			$table->addUniqueKey('minecraft_uuid');
		});

		// One-time codes from /link. A new code for the same player replaces the old one.
		$sm->createTable('xf_mcn_craftlink_link_code', function (Create $table)
		{
			$table->addColumn('code', 'varchar', 32);
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			$table->addColumn('minecraft_name', 'varchar', 17);
			// The key of the game server that asked, so its link job goes back to that server
			$table->addColumn('api_key_id', 'int')->setDefault(0);
			$table->addColumn('expiry_date', 'int');
			$table->addPrimaryKey('code');
			$table->addUniqueKey('minecraft_uuid');
		});

		// Work queued for game servers. A server claims a job for a lease, then completes or fails it.
		$sm->createTable('xf_mcn_craftlink_job', function (Create $table)
		{
			$table->addColumn('job_id', 'int')->autoIncrement();
			$table->addColumn('job_type', 'varchar', 50);
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			$table->addColumn('minecraft_name', 'varchar', 17);
			$table->addColumn('payload', 'blob');
			// 0: any server may claim it
			$table->addColumn('target_api_key_id', 'int')->setDefault(0);
			$table->addColumn('claimed_by', 'int')->setDefault(0);
			$table->addColumn('claimed_until', 'int')->setDefault(0);
			$table->addColumn('attempts', 'int')->setDefault(0);
			$table->addColumn('failed', 'tinyint', 3)->setDefault(0);
			$table->addColumn('create_date', 'int');
			$table->addKey(['failed', 'claimed_until']);
		});
	}

	public function installStep2()
	{
		// Members who can view the forum may link, which by default is every registered member.
		$this->applyGlobalPermission('mcnCraftlink', 'link', 'general', 'view');
	}

	public function uninstallStep1()
	{
		$sm = $this->schemaManager();
		$sm->dropTable('xf_mcn_craftlink_job');
		$sm->dropTable('xf_mcn_craftlink_link_code');
		$sm->dropTable('xf_mcn_craftlink_link');
	}
}
