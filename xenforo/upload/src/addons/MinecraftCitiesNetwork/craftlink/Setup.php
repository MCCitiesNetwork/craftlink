<?php

namespace MinecraftCitiesNetwork\craftlink;

use XF\AddOn\AbstractSetup;
use XF\AddOn\StepRunnerInstallTrait;
use XF\AddOn\StepRunnerUninstallTrait;
use XF\AddOn\StepRunnerUpgradeTrait;
use XF\Db\Schema\Alter;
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

		$this->createPunishmentTables();
		$this->createActionTables();
		$this->createAppealTables();
		$this->alterForActions();
		$this->createVoteTables();
	}

	public function installStep2()
	{
		// Members who can view the forum may link, which by default is every registered member.
		$this->applyGlobalPermission('mcnCraftlink', 'link', 'general', 'view');
		$this->applyPunishmentPermissions();
		$this->applyVotePermissions();
	}

	public function upgrade20070Step1()
	{
		$this->createPunishmentTables();
	}

	public function upgrade20070Step2()
	{
		$this->applyPunishmentPermissions();
	}

	public function upgrade30070Step1()
	{
		// Nobody gets the new permissions: an administrator gives them out.
		$this->createActionTables();
		$this->createAppealTables();
		$this->alterForActions();
	}

	public function upgrade40070Step1()
	{
		$this->createVoteTables();
	}

	public function upgrade40070Step2()
	{
		$this->applyVotePermissions();
	}

	public function uninstallStep1()
	{
		// While the add-on's code can still be found, so that the files themselves go too.
		foreach (\XF::finder('XF:Attachment')->where('content_type', 'mcn_craftlink_message')->fetch() AS $attachment)
		{
			$attachment->delete();
		}

		$sm = $this->schemaManager();
		$sm->dropTable('xf_mcn_craftlink_action');
		$sm->dropTable('xf_mcn_craftlink_appeal');
		$sm->dropTable('xf_mcn_craftlink_appeal_code');
		$sm->dropTable('xf_mcn_craftlink_appeal_message');
		$sm->dropTable('xf_mcn_craftlink_appeal_vote');
		$sm->dropTable('xf_mcn_craftlink_code_attempt');
		$sm->dropTable('xf_mcn_craftlink_job');
		$sm->dropTable('xf_mcn_craftlink_link_code');
		$sm->dropTable('xf_mcn_craftlink_link');
		$sm->dropTable('xf_mcn_craftlink_mapping');
		$sm->dropTable('xf_mcn_craftlink_punishment');
		$sm->dropTable('xf_mcn_craftlink_punishment_sync');
		$sm->dropTable('xf_mcn_craftlink_reported');
		$sm->dropTable('xf_mcn_craftlink_server');
		$sm->dropTable('xf_mcn_craftlink_server_instance');
		$sm->dropTable('xf_mcn_craftlink_vote');
		$sm->dropTable('xf_mcn_craftlink_vote_total');
		$sm->dropTable('xf_mcn_craftlink_voter');
	}

	public function uninstallStep2()
	{
		$this->uninstallContentTypeData(['mcn_craftlink_action', 'mcn_craftlink_appeal', 'mcn_craftlink_message']);
	}

	protected function createPunishmentTables(): void
	{
		$sm = $this->schemaManager();

		// Punishments the game servers sent. They belong to the Minecraft account, linked or not.
		$sm->createTable('xf_mcn_craftlink_punishment', function (Create $table)
		{
			$table->addColumn('punishment_id', 'int')->autoIncrement();
			$table->addColumn('source', 'varchar', 20);
			// The punishment's own ID in the source
			$table->addColumn('source_id', 'bigint');
			$table->addColumn('punishment_type', 'varchar', 11);
			$table->addColumn('minecraft_uuid', 'varchar', 36)->setDefault('');
			$table->addColumn('minecraft_name', 'varchar', 17)->setDefault('');
			$table->addColumn('reason', 'text');
			$table->addColumn('staff_uuid', 'varchar', 36)->setDefault('');
			$table->addColumn('staff_name', 'varchar', 17)->setDefault('');
			$table->addColumn('start_date', 'int')->setDefault(0);
			// 0: permanent. A bigint, because a 100-year ban ends after an int does, in 2106.
			$table->addColumn('end_date', 'bigint')->setDefault(0);
			$table->addColumn('is_lifted', 'tinyint', 3)->setDefault(0);
			// 0: not known
			$table->addColumn('lifted_date', 'int')->setDefault(0);
			$table->addColumn('lifted_by_uuid', 'varchar', 36)->setDefault('');
			$table->addColumn('lifted_by_name', 'varchar', 17)->setDefault('');
			// When a game server last sent it, so a full read can tell what is gone
			$table->addColumn('report_date', 'int')->setDefault(0);
			$table->addUniqueKey(['source', 'source_id']);
			$table->addKey(['minecraft_uuid', 'start_date']);
			$table->addKey(['start_date', 'source_id']);
			$table->addKey(['punishment_type', 'start_date', 'source_id']);
			$table->addKey(['punishment_type', 'is_lifted', 'end_date']);
			$table->addKey('minecraft_name');
		});

		// Which game server is reading each source's history, and how far it has got.
		$sm->createTable('xf_mcn_craftlink_punishment_sync', function (Create $table)
		{
			$table->addColumn('source', 'varchar', 20);
			$table->addColumn('api_key_id', 'int')->setDefault(0);
			$table->addColumn('instance_id', 'varchar', 36)->setDefault('');
			$table->addColumn('lease_until', 'int')->setDefault(0);
			$table->addColumn('cursor_start', 'int')->setDefault(0);
			// 0: history is read from the beginning
			$table->addColumn('cursor_id', 'bigint')->setDefault(0);
			// What the servers have said they recognise, as a JSON list
			$table->addColumn('labels', 'blob');
			// When the running full read started, 0 when none is running
			$table->addColumn('read_started', 'int')->setDefault(0);
			// 1: the last full read missed so many punishments that none were deleted
			$table->addColumn('removal_held', 'tinyint', 3)->setDefault(0);
			$table->addPrimaryKey('source');
		});
	}

	protected function createActionTables(): void
	{
		// What staff asked game servers to do to punishments. Never cleaned up: it is the log.
		$this->schemaManager()->createTable('xf_mcn_craftlink_action', function (Create $table)
		{
			$table->addColumn('action_id', 'int')->autoIncrement();
			$table->addColumn('job_id', 'int')->setDefault(0);
			// The appeal it accepts, 0 when none
			$table->addColumn('appeal_id', 'int')->setDefault(0);
			$this->addPunishmentCopy($table);
			$table->addColumn('action', 'varchar', 10);
			// Null: not changed
			$table->addColumn('new_reason', 'text')->nullable();
			// Null: not changed. 0: permanent.
			$table->addColumn('new_end_date', 'bigint')->nullable();
			$table->addColumn('user_id', 'int');
			$table->addColumn('username', 'varchar', 50);
			$table->addColumn('state', 'varchar', 12);
			$table->addColumn('refusal', 'varchar', 20)->setDefault('');
			$table->addColumn('warnings', 'varchar', 100)->setDefault('');
			// The key of the game server that answered
			$table->addColumn('api_key_id', 'int')->setDefault(0);
			$table->addColumn('create_date', 'int');
			$table->addColumn('expiry_date', 'int');
			$table->addColumn('finish_date', 'int')->setDefault(0);
			$table->addKey('job_id');
			$table->addKey(['source', 'source_id', 'state']);
			$table->addKey(['state', 'expiry_date']);
			$table->addKey('create_date');
			$table->addKey('user_id');
		});
	}

	protected function createAppealTables(): void
	{
		$sm = $this->schemaManager();

		// A punishment can have several, but only one open at a time.
		$sm->createTable('xf_mcn_craftlink_appeal', function (Create $table)
		{
			$table->addColumn('appeal_id', 'int')->autoIncrement();
			$this->addPunishmentCopy($table);
			$table->addColumn('user_id', 'int');
			$table->addColumn('username', 'varchar', 50);
			$table->addColumn('state', 'varchar', 10);
			// What accepting it did: lifted or changed
			$table->addColumn('outcome', 'varchar', 10)->setDefault('');
			$table->addColumn('create_date', 'int');
			$table->addColumn('last_message_date', 'int');
			// 1: the last message is the player's
			$table->addColumn('awaiting_staff', 'tinyint', 3)->setDefault(1);
			$table->addColumn('decide_date', 'int')->setDefault(0);
			$table->addColumn('decide_user_id', 'int')->setDefault(0);
			$table->addColumn('decide_username', 'varchar', 50)->setDefault('');
			// 0: the player stopped emails about it
			$table->addColumn('email', 'tinyint', 3)->setDefault(1);
			$table->addKey(['source', 'source_id', 'state']);
			$table->addKey(['state', 'awaiting_staff', 'last_message_date']);
			$table->addKey('user_id');
		});

		$sm->createTable('xf_mcn_craftlink_appeal_message', function (Create $table)
		{
			$table->addColumn('message_id', 'int')->autoIncrement();
			$table->addColumn('appeal_id', 'int');
			$table->addColumn('user_id', 'int');
			$table->addColumn('username', 'varchar', 50);
			$table->addColumn('is_staff', 'tinyint', 3)->setDefault(0);
			$table->addColumn('message', 'text');
			// The form's questions and answers, as JSON; null for a plain message
			$table->addColumn('answers', 'mediumblob')->nullable();
			$table->addColumn('attach_count', 'int')->setDefault(0);
			$table->addColumn('message_date', 'int');
			$table->addKey(['appeal_id', 'message_date']);
			$table->addKey('user_id');
		});

		// Not unique per member: deleted members' votes all have user 0. The service keeps it to one each.
		$sm->createTable('xf_mcn_craftlink_appeal_vote', function (Create $table)
		{
			$table->addColumn('vote_id', 'int')->autoIncrement();
			$table->addColumn('appeal_id', 'int');
			$table->addColumn('user_id', 'int');
			$table->addColumn('username', 'varchar', 50);
			$table->addColumn('is_for', 'tinyint', 3);
			$table->addColumn('vote_date', 'int');
			$table->addKey(['appeal_id', 'user_id']);
			$table->addKey('user_id');
		});

		// The short codes shown on ban screens, one for each player.
		$sm->createTable('xf_mcn_craftlink_appeal_code', function (Create $table)
		{
			$table->addColumn('code', 'char', 8);
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			$table->addColumn('minecraft_name', 'varchar', 17);
			$table->addColumn('api_key_id', 'int')->setDefault(0);
			$table->addColumn('expiry_date', 'int');
			$table->addPrimaryKey('code');
			$table->addUniqueKey('minecraft_uuid');
		});

		// Wrong codes typed, to limit guessing. Apart from XenForo's failed logins, so they never block one.
		$sm->createTable('xf_mcn_craftlink_code_attempt', function (Create $table)
		{
			$table->addColumn('attempt_id', 'int')->autoIncrement();
			// An IPv6 address is cut to its /64
			$table->addColumn('ip', 'varbinary', 16);
			$table->addColumn('attempt_date', 'int');
			$table->addKey(['ip', 'attempt_date']);
			$table->addKey('attempt_date');
		});
	}

	/** Which punishment a row is about, and how it was then: the punishment's own row can be deleted and stored again. */
	protected function addPunishmentCopy(Create $table): void
	{
		$table->addColumn('source', 'varchar', 20);
		$table->addColumn('source_id', 'bigint');
		$table->addColumn('punishment_type', 'varchar', 11);
		$table->addColumn('minecraft_uuid', 'varchar', 36)->setDefault('');
		$table->addColumn('minecraft_name', 'varchar', 17)->setDefault('');
		$table->addColumn('reason', 'text');
		$table->addColumn('start_date', 'int')->setDefault(0);
		$table->addColumn('end_date', 'bigint')->setDefault(0);
	}

	protected function alterForActions(): void
	{
		$sm = $this->schemaManager();
		// The forum account that lifted it, when it was lifted from the forum
		$sm->alterTable('xf_mcn_craftlink_punishment', function (Alter $table)
		{
			$table->addColumn('lifted_by_user_id', 'int')->setDefault(0);
			$table->addColumn('lifted_by_username', 'varchar', 50)->setDefault('');
		});
		// The staff actions the server can carry out, as in the API, joined by commas
		$sm->alterTable('xf_mcn_craftlink_server', function (Alter $table)
		{
			$table->addColumn('actions', 'varchar', 50)->setDefault('');
		});
		// 1: swapped for a code from a ban screen, so the player goes on to their appeals
		$sm->alterTable('xf_mcn_craftlink_link_code', function (Alter $table)
		{
			$table->addColumn('for_appeal', 'tinyint', 3)->setDefault(0);
		});
	}

	protected function createVoteTables(): void
	{
		$sm = $this->schemaManager();

		// Each vote from a vote site, for 60 days: enough to count it once, for check marks and for the last 30 days
		$sm->createTable('xf_mcn_craftlink_vote', function (Create $table)
		{
			// Made by the game server, so a repeated report counts once
			$table->addColumn('vote_id', 'varchar', 36);
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			// Up to 100 characters as they were sent: bytes, so accents and emoji stay and count
			$table->addColumn('site', 'varbinary', 400);
			$table->addColumn('vote_date', 'int');
			$table->addPrimaryKey('vote_id');
			$table->addKey(['minecraft_uuid', 'vote_date']);
			$table->addKey('vote_date');
		});

		// A player's votes in one month, such as 202612
		$sm->createTable('xf_mcn_craftlink_vote_total', function (Create $table)
		{
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			$table->addColumn('vote_month', 'int');
			$table->addColumn('vote_count', 'int');
			$table->addPrimaryKey(['minecraft_uuid', 'vote_month']);
			$table->addKey(['vote_month', 'vote_count']);
		});

		$sm->createTable('xf_mcn_craftlink_voter', function (Create $table)
		{
			$table->addColumn('minecraft_uuid', 'varchar', 36);
			// The name the last vote came with
			$table->addColumn('minecraft_name', 'varchar', 17);
			$table->addColumn('vote_count', 'int')->setDefault(0);
			// In the last 30 days, counted again each hour
			$table->addColumn('recent_count', 'int')->setDefault(0);
			$table->addPrimaryKey('minecraft_uuid');
			$table->addKey('vote_count');
		});
	}

	protected function applyPunishmentPermissions(): void
	{
		// The portal is for those who can view warnings. The Deported notice is for everyone.
		$this->applyGlobalPermission('mcnCraftlink', 'viewPunishments', 'general', 'viewWarning');
		$this->applyGlobalPermission('mcnCraftlink', 'viewPunishmentStaff', 'general', 'viewWarning');
		$this->applyGlobalPermission('mcnCraftlink', 'viewDeportedNotice', 'general', 'view');
	}

	protected function applyVotePermissions(): void
	{
		$this->applyGlobalPermission('mcnCraftlink', 'viewVotes', 'general', 'view');
	}
}
