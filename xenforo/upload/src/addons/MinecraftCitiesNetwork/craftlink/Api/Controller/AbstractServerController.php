<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use XF\Api\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** The base for every endpoint a game server calls. See contract/v1. */
abstract class AbstractServerController extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertApiScope('craftlink:server');
		if ($this->isUpgrading())
		{
			// Game servers try again after any 5xx. Not a phrase, because new phrases aren't installed yet either.
			throw $this->exception($this->apiError('CraftLink is being upgraded. Try again in a moment.', 'craftlink_upgrading', null, 503));
		}
	}

	/** Whether these files are newer than the installed version, so tables they need may not be there yet. Older files, put back by hand, may go on. */
	private function isUpgrading(): bool
	{
		$files = json_decode((string) file_get_contents(dirname(__DIR__, 2) . '/addon.json'), true)['version_id'] ?? null;
		$installed = $this->app()->container('addon.cache')['MinecraftCitiesNetwork/craftlink'] ?? null;
		return $files === null || $installed < $files;
	}

	// A game server uses a guest key, which acts as the guest user, so XenForo's guest checks would cut
	// every game server off on a private forum or while the board is closed. These endpoints show no
	// forum content, and the craftlink:server scope checked above is their authorisation.
	public function assertViewingPermissions($action)
	{
	}

	public function assertBoardActive($action)
	{
	}

	public const MAX_BATCH = 50;

	// The refusals a player's details can get: each code's phrase and HTTP status.
	protected const ERRORS = [
		'craftlink_invalid_uuid' => ['mcn_craftlink_invalid_uuid', 400],
		'craftlink_invalid_name' => ['mcn_craftlink_invalid_name', 400],
		'craftlink_invalid_groups' => ['mcn_craftlink_invalid_groups', 400],
		'craftlink_not_linked' => ['mcn_craftlink_not_linked_api', 404],
	];

	/** The error reply for one of ERRORS' codes. */
	protected function codeError(string $code)
	{
		[$phrase, $status] = self::ERRORS[$code];
		return $this->apiError(\XF::phrase($phrase), $code, null, $status);
	}

	/** Whether the value is a list of 1 to MAX_BATCH items, as every batch call takes. */
	protected function isBatch($value): bool
	{
		return is_array($value) && $value && count($value) <= self::MAX_BATCH && array_values($value) === $value;
	}

	/** Whether the value is a list of strings, perhaps an empty one. */
	protected function isStringList($value): bool
	{
		return is_array($value) && array_is_list($value) && !array_filter($value, fn($item) => !is_string($item));
	}

	protected function invalidBatch()
	{
		return $this->apiError(\XF::phrase('mcn_craftlink_invalid_batch', ['max' => self::MAX_BATCH]), 'craftlink_invalid_batch', null, 400);
	}

	/** The UUID in the uuid input, lower case with hyphens; a 400 reply when it isn't one. */
	protected function assertUuidInput(): string
	{
		$uuid = MinecraftId::uuid($this->filter('uuid', 'str'));
		if ($uuid === null)
		{
			throw $this->exception($this->codeError('craftlink_invalid_uuid'));
		}
		return $uuid;
	}

	/** The Minecraft name in the name input; a 400 reply when it isn't one. */
	protected function assertNameInput(): string
	{
		$name = MinecraftId::name($this->filter('name', 'str'));
		if ($name === null)
		{
			throw $this->exception($this->codeError('craftlink_invalid_name'));
		}
		return $name;
	}
}
