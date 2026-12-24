<?php

namespace Tests;

use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use XF\Api\ErrorMessage;
use XF\Entity\User;
use XF\Mvc\Reply\AbstractReply;
use XF\Mvc\Reply\Error;
use XF\Phrase;

/**
 * Boots the test forum in-process, with only CraftLink's class extensions and listeners loaded.
 * Compare with vendor/hampel/xenforo-test-framework/tests/TestCase.php after each framework upgrade.
 *
 * The forum is XF_ROOT when set (CI), else the local test forum next to this repo.
 */
abstract class TestCase extends \Hampel\Testing\TestCase
{
	public const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
	public const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
	/** The game server's instance ID. */
	protected const INSTANCE = '7d9f3c52-1f0e-4a57-9d0b-3a1f0c9b8e21';

	// From xenforo/php-tests to the forum: craftlink sits in xenforo-dev/addons, next to www.
	protected $rootDir = '../../../../www';

	protected $addonsToLoad = ['MinecraftCitiesNetwork/craftlink'];

	public static function setUpBeforeClass(): void
	{
		static::startXenForoBeforeTheFirstTest(self::forumRoot());
		parent::setUpBeforeClass();
	}

	protected function setUp(): void
	{
		$this->rootDir = self::forumRoot();
		parent::setUp();

		// Api routes check general.view before any add-on code runs.
		$this->actingAsMember([], ['general' => ['view' => true]]);

		// Start from no CraftLink data, whatever the forum holds. Inside the test's transaction, so
		// rolled back with it.
		if (in_array(\Hampel\Testing\Concerns\UsesDatabaseTransactions::class, class_uses($this), true))
		{
			foreach (['link', 'link_code', 'job', 'reported', 'mapping', 'server', 'server_instance', 'punishment', 'punishment_sync',
				'action', 'appeal', 'appeal_message', 'appeal_vote', 'appeal_code', 'code_attempt',
				'vote', 'vote_total', 'voter'] AS $table)
			{
				\XF::db()->delete("xf_mcn_craftlink_$table", '1=1');
			}
		}
	}

	private static function forumRoot(): string
	{
		return getenv('XF_ROOT') ?: '../../../../www';
	}

	/** Acts as a game server: a key holding only CraftLink's scope, with this id and title. */
	protected function actingAsServer(int $keyId = 900001, string $title = 'Test server A'): \XF\Entity\ApiKey
	{
		$key = $this->actingAsApiKey(['is_super_user' => false, 'allow_all_scopes' => false,
			'scopes' => ['craftlink:server'], 'title' => $title]);
		$key->setTrusted('api_key_id', $keyId);
		return $key;
	}

	/** Calls api/craftlink/<path> as the current key; a body is the request's JSON. */
	protected function api(string $method, string $path, array $body = []): AbstractReply
	{
		return $this->dispatch('craftlink/' . $path, 'api', $body, [], $method);
	}

	/** The reply is an API error with this status and code, which is what the plugin branches on. */
	protected function assertApiError(AbstractReply $reply, int $status, string $code, ?array $params = null): void
	{
		$this->assertInstanceOf(Error::class, $reply, $this->describeReply($reply));
		$this->assertSame($status, $reply->getResponseCode());
		$error = $reply->getErrors()[0] ?? null;
		$this->assertSame($code, $this->errorCode($error));
		if ($params !== null)
		{
			$this->assertInstanceOf(ErrorMessage::class, $error);
			$this->assertSame($params, $error->getParams());
		}
	}

	/** The code XenForo's API renderer gives an error (XF\Api\Mvc\Renderer\Api::getCodeFromError). */
	private function errorCode($error): string
	{
		if ($error instanceof ErrorMessage)
		{
			return $error->getCode();
		}
		if ($error instanceof Phrase)
		{
			$parts = explode('.', $error->getName(), 2);
			return $parts[0] === 'api_error' && isset($parts[1]) ? $parts[1] : $error->getName();
		}
		return 'unknown_api_error';
	}

	/** The reply is a success; returns its rendered body, as the plugin would read it. */
	protected function apiBody(AbstractReply $reply): array
	{
		$this->assertReplyIsApiResult($reply);
		return json_decode(json_encode($this->replyApiResult($reply)), true);
	}

	protected function linkUser(User $user, string $uuid, string $name): void
	{
		$this->createEntity('MinecraftCitiesNetwork\craftlink:Link', [
			'user_id' => $user->user_id, 'minecraft_uuid' => $uuid, 'minecraft_name' => $name,
		]);
	}

	/** Queues a job row as the forum would, and returns its id. */
	protected function queueJob(string $type, int $targetKeyId = 0, ?int $created = null, array $payload = []): int
	{
		$db = \XF::db();
		$db->insert('xf_mcn_craftlink_job', [
			'job_type' => $type,
			'minecraft_uuid' => self::NOTCH,
			'minecraft_name' => 'Notch',
			'payload' => json_encode((object) $payload),
			'target_api_key_id' => $targetKeyId,
			'create_date' => $created ?? \XF::$time,
		]);
		return (int) $db->lastInsertId();
	}

	/** A punishment as a game server sends it. */
	protected static function punishment(int $id, array $changes = []): array
	{
		return $changes + ['id' => $id, 'type' => 'ban', 'uuid' => self::NOTCH, 'name' => 'Notch', 'reason' => 'Griefing',
			'staff_uuid' => self::JEB, 'staff_name' => 'jeb_', 'started_at' => 1798761600, 'ends_at' => null,
			'lifted' => false, 'lifted_at' => null, 'lifted_by_uuid' => null, 'lifted_by_name' => null];
	}

	/** Stores a punishment as the server syncing them sends it, and returns it. The changes are the API's fields. */
	protected function storedPunishment(int $id, array $changes = []): Punishment
	{
		$repo = \XF::repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		$this->assertNull($repo->store('libertybans', self::punishment($id, $changes), true));
		return $this->freshPunishment($id);
	}

	/** The punishment as the database has it now. */
	protected function freshPunishment(int $id): Punishment
	{
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:Punishment');
		\XF::em()->clearEntityCache('MinecraftCitiesNetwork\craftlink:Action');
		return \XF::em()->findOne('MinecraftCitiesNetwork\craftlink:Punishment', ['source' => 'libertybans', 'source_id' => $id]);
	}

	/** Reports a server that can carry out these staff actions, this many seconds ago. */
	protected function serverCanAct(array $actions = ['punishment', 'deportation'], int $secondsAgo = 0, int $keyId = 900001): void
	{
		\XF::db()->insert('xf_mcn_craftlink_server', ['api_key_id' => $keyId, 'report_date' => \XF::$time - $secondsAgo,
			'actions' => implode(',', $actions)], true);
	}

	/** A saved member with these CraftLink permissions. */
	protected function staff(array $permissions, string $name = 'cl_staff'): User
	{
		$user = $this->createUserAccount($name, ['email' => md5($name) . '@example.com']);
		$this->setVisitorPermissions($user, ['general' => ['view' => true],
			'mcnCraftlink' => ['viewPunishments' => true] + array_fill_keys($permissions, true)]);
		return $user;
	}

	/** A sample from contract/v1. */
	protected static function sample(string $file): array
	{
		return json_decode(file_get_contents(dirname(__DIR__, 3) . '/contract/v1/' . $file), true);
	}

	protected function dbValue(string $sql, $params = [])
	{
		return \XF::db()->fetchOne($sql, $params);
	}
}
