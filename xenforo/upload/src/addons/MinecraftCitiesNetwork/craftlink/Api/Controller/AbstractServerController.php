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

	/** The UUID in the uuid input, lower case with hyphens; a 400 reply when it isn't one. */
	protected function assertUuidInput(): string
	{
		$uuid = MinecraftId::uuid($this->filter('uuid', 'str'));
		if ($uuid === null)
		{
			throw $this->exception($this->apiError(\XF::phrase('mcn_craftlink_invalid_uuid'), 'craftlink_invalid_uuid', null, 400));
		}
		return $uuid;
	}

	/** The Minecraft name in the name input; a 400 reply when it isn't one. */
	protected function assertNameInput(): string
	{
		$name = MinecraftId::name($this->filter('name', 'str'));
		if ($name === null)
		{
			throw $this->exception($this->apiError(\XF::phrase('mcn_craftlink_invalid_name'), 'craftlink_invalid_name', null, 400));
		}
		return $name;
	}
}
