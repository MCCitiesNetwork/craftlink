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
			// Set by each claim, so a claim reads back only the jobs it took
			$table->addColumn('claim_token', 'varchar', 32)->setDefault('');
			$table->addColumn('attempts', 'int')->setDefault(0);
			$table->addColumn('failed', 'tinyint', 3)->setDefault(0);
			$table->addColumn('create_date', 'int');
			$table->addKey(['failed', 'claimed_until']);
		});

		// The groups and tracks a game server last reported for a linked user, as JSON lists. Kept so
		// mapping edits can be re-applied without asking the game servers.
		$sm->createTable('xf_mcn_craftlink_reported', function (Create $table)
		{
			$table->addColumn('user_id', 'int');
			$table->addColumn('minecraft_groups', 'blob');
			$table->addColumn('minecraft_tracks', 'blob');
			// The forum groups sync applied from this report, so it can take them away again later.
			$table->addColumn('applied_group_ids', 'blob');
			$table->addPrimaryKey('user_id');
		});

		// The latest status report from each game server, by its API key.
		$sm->createTable('xf_mcn_craftlink_server', function (Create $table)
		{
			$table->addColumn('api_key_id', 'int');
			$table->addColumn('players_online', 'int')->setDefault(0);
			$table->addColumn('players_max', 'int')->setDefault(0);
			$table->addColumn('report_date', 'int');
			// When more than one game server last reported with this key, 0 if never
			$table->addColumn('shared_key_date', 'int')->setDefault(0);
			$table->addPrimaryKey('api_key_id');
		});

		// Each running plugin reporting with a key, in the last few minutes. Finds keys shared by servers.
		$sm->createTable('xf_mcn_craftlink_server_instance', function (Create $table)
		{
			$table->addColumn('api_key_id', 'int');
			$table->addColumn('instance_id', 'varchar', 36);
			$table->addColumn('report_date', 'int');
			$table->addPrimaryKey(['api_key_id', 'instance_id']);
		});

		// LuckPerms group or track -> forum group. One row per forum group.
		$sm->createTable('xf_mcn_craftlink_mapping', function (Create $table)
		{
			$table->addColumn('source_type', 'varchar', 5);
			$table->addColumn('source_name', 'varchar', 64);
			$table->addColumn('user_group_id', 'int');
			$table->addPrimaryKey(['source_type', 'source_name', 'user_group_id']);
			$table->addKey('user_group_id');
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
		$sm->dropTable('xf_mcn_craftlink_mapping');
		$sm->dropTable('xf_mcn_craftlink_reported');
		$sm->dropTable('xf_mcn_craftlink_server');
		$sm->dropTable('xf_mcn_craftlink_server_instance');
	}
}
