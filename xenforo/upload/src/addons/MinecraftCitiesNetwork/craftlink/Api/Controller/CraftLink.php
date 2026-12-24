<?php

namespace MinecraftCitiesNetwork\craftlink\Api\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\AppealCodeRepository;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;

/** api/craftlink/handshake, link-codes and appeal-codes. See contract/v1. */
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
			// "appeals": appeal-codes, listed even while appeals are off. "votes": votes/batch.
			'features' => ['batch', 'punishments', 'actions', 'appeals', 'votes'],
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

		$linkCode = $links->createCode($uuid, $name, \XF::apiKey()->api_key_id, 60 * (int) $this->options()->mcnCraftlinkCodeLifetime);

		return $this->apiResult([
			'url' => $this->app()->router('public')->buildLink('canonical:craftlink/link', $linkCode),
			'expires_at' => $linkCode->expiry_date,
		]);
	}

	/** What a ban screen tells a player about appealing. */
	public function actionPostAppealCodes()
	{
		if (!$this->options()->mcnCraftlinkAppeals)
		{
			return $this->apiError(\XF::phrase('mcn_craftlink_appeals_off_api'), 'craftlink_appeals_off', null, 403);
		}
		$uuid = $this->assertUuidInput();
		$name = $this->assertNameInput();

		/** @var LinkRepository $links */
		$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
		/** @var AppealCodeRepository $codes */
		$codes = $this->repository('MinecraftCitiesNetwork\craftlink:AppealCodeRepository');
		$linked = (bool) $links->findByUuid($uuid);

		return $this->apiResult([
			'url' => $this->app()->router('public')->buildLink('canonical:appeals'),
			'code' => $linked ? null : $codes->issue($uuid, $name, \XF::apiKey()->api_key_id),
			'expires_at' => $linked ? null : \XF::$time + AppealCodeRepository::LIFETIME,
		]);
	}
}
