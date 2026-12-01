<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Pub\Controller;

/** Loads the member's Minecraft link with the member, so the profile and hover card show it without another query. */
class MemberController extends XFCP_MemberController
{
	protected function assertViewableUser($userId, array $extraWith = [], $basicProfileOnly = false)
	{
		$extraWith[] = 'CraftLink';
		return parent::assertViewableUser($userId, $extraWith, $basicProfileOnly);
	}
}
