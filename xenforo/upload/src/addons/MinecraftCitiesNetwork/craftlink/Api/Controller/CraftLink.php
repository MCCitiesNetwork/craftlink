<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use XF\Api\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/**
 * The game server API: api/craftlink/handshake and api/craftlink/link-codes. See contract/v1.
 */
class CraftLink extends AbstractController
{
	public const API_VERSION = 1;
	public const ADDON_ID = 'MinecraftCitiesNetwork/craftlink';

	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertApiScope('craftlink:server');
	}

	// A guest key acts as the guest user, so XenForo's guest checks would cut every game server
	// off on a private forum or while the board is closed. These endpoints show no forum content,
	// and the craftlink:server scope is their authorisation.
	public function assertViewingPermissions($action)
	{
	}

	public function assertBoardActive($action)
	{
	}

	public function actionGetHandshake()
	{
		/** @var \XF\Entity\AddOn $addOn */
		$addOn = $this->em()->find('XF:AddOn', self::ADDON_ID);

		return $this->apiResult([
			'api_version' => self::API_VERSION,
			'addon_version' => $addOn ? $addOn->version_string : '',
			'server_name' => \XF::apiKey()->title,
		]);
	}

	public function actionPostLinkCodes()
	{
		$uuid = MinecraftId::uuid($this->filter('uuid', 'str'));
		if ($uuid === null)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_uuid'), 'craftlink_invalid_uuid', null, 400);
		}
		$name = MinecraftId::name($this->filter('name', 'str'));
		if ($name === null)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_invalid_name'), 'craftlink_invalid_name', null, 400);
		}

		/** @var Link|null $link */
		$link = $this->em()->findOne('MinecraftCitiesNetwork\craftlink:Link', ['minecraft_uuid' => $uuid], ['User']);
		if ($link)
		{
			$forumUsername = $link->User ? $link->User->username : '';
			return $this->apiError(
				\XF::phrase('mcn_craftlink_already_linked', ['forum_username' => $forumUsername]),
				'craftlink_already_linked',
				['forum_username' => $forumUsername],
				409
			);
		}

		$expiry = \XF::$time + 60 * (int) $this->options()->mcnCraftlinkCodeLifetime;
		$code = bin2hex(random_bytes(16));

		$db = $this->app()->db();
		$db->beginTransaction();
		// One live code per player: a new /link replaces the last one.
		$db->delete('xf_mcn_craftlink_link_code', 'minecraft_uuid = ?', $uuid);
		/** @var LinkCode $linkCode */
		$linkCode = $this->em()->create('MinecraftCitiesNetwork\craftlink:LinkCode');
		$linkCode->bulkSet([
			'code' => $code,
			'minecraft_uuid' => $uuid,
			'minecraft_name' => $name,
			'api_key_id' => \XF::apiKey()->api_key_id,
			'expiry_date' => $expiry,
		]);
		$linkCode->save(true, false);
		$db->commit();

		return $this->apiResult([
			'url' => $this->app()->router('public')->buildLink('canonical:craftlink/link', $linkCode),
			'expires_at' => $expiry,
		]);
	}
}
