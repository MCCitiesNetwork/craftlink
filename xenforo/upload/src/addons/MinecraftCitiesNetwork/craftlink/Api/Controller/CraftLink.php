<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;

/** api/craftlink/handshake and api/craftlink/link-codes. See contract/v1. */
class CraftLink extends AbstractServerController
{
	public const API_VERSION = 1;
	public const ADDON_ID = 'MinecraftCitiesNetwork/craftlink';

	public function actionGetHandshake()
	{
		/** @var \XF\Entity\AddOn $addOn */
		$addOn = $this->em()->find('XF:AddOn', self::ADDON_ID);

		return $this->apiResult([
			'api_version' => self::API_VERSION,
			'addon_version' => $addOn ? $addOn->version_string : '',
			'server_name' => \XF::apiKey()->title,
			// What this forum offers beyond version 1's first calls. "batch": players/groups-batch and jobs/complete-batch.
			// "punishments": the punishments/ calls. "actions": jobs/{id}/result, and types and actions in other calls.
			'features' => ['batch', 'punishments', 'actions'],
		]);
	}

	public function actionPostLinkCodes()
	{
		$uuid = $this->assertUuidInput();
		$name = $this->assertNameInput();

		/** @var LinkRepository $links */
		$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		$link = $links->findByUuid($uuid);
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

		$db = $this->app()->db();
		$db->beginTransaction();
		// One live code per player: a new /link replaces the last one.
		$db->delete('xf_mcn_craftlink_link_code', 'minecraft_uuid = ?', $uuid);
		/** @var LinkCode $linkCode */
		$linkCode = $this->em()->create('MinecraftCitiesNetwork\craftlink:LinkCode');
		$linkCode->bulkSet([
			'code' => bin2hex(random_bytes(16)),
			'minecraft_uuid' => $uuid,
			'minecraft_name' => $name,
			'api_key_id' => \XF::apiKey()->api_key_id,
			'expiry_date' => \XF::$time + 60 * (int) $this->options()->mcnCraftlinkCodeLifetime,
		]);
		$linkCode->save(true, false);
		$db->commit();

		return $this->apiResult([
			'url' => $this->app()->router('public')->buildLink('canonical:craftlink/link', $linkCode),
			'expires_at' => $linkCode->expiry_date,
		]);
	}
}
