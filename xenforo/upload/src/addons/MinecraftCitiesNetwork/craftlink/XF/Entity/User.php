<?php

namespace MinecraftCitiesNetwork\craftlink\XF\Entity;

use XF\Mvc\Entity\Structure;

/**
 * Adds the user's Minecraft link, and removes it when the user is deleted.
 *
 * @property-read \MinecraftCitiesNetwork\craftlink\Entity\Link|null $CraftLink
 */
class User extends XFCP_User
{
	/** The vote sites this member has voted on today, once asked for */
	private ?array $craftLinkSitesToday = null;

	public static function getStructure(Structure $structure)
	{
		$structure = parent::getStructure($structure);

		$structure->relations['CraftLink'] = [
			'entity' => 'MinecraftCitiesNetwork\craftlink:Link',
			'type' => self::TO_ONE,
			'conditions' => 'user_id',
			'primary' => true,
		];

		return $structure;
	}

	/** Whether this user may open the punishments portal and players' pages. */
	public function canViewCraftLinkPunishments(): bool
	{
		return $this->hasPermission('mcnCraftlink', 'viewPunishments');
	}

	/** Whether this user may see who gave and lifted punishments. */
	public function canViewCraftLinkPunishmentStaff(): bool
	{
		return $this->hasPermission('mcnCraftlink', 'viewPunishmentStaff');
	}

	/** Whether this user may read, answer and decide players' appeals. */
	public function canHandleCraftLinkAppeals(): bool
	{
		return $this->user_id && $this->hasPermission('mcnCraftlink', 'handleAppeals');
	}

	/** Whether this user may see the top voters and members' votes. */
	public function canViewCraftLinkVotes(): bool
	{
		return $this->hasPermission('mcnCraftlink', 'viewVotes');
	}

	/** Whether to show this user the link to the top voters. */
	public function hasCraftLinkVotesPage(): bool
	{
		return $this->canViewCraftLinkVotes() && $this->getCraftLinkVoteRepo()->hasVotes();
	}

	/**
	 * Whether this member has voted on the site since midnight in their time zone. For the forum's own
	 * vote page: see the README.
	 *
	 * @param string $site the name the vote site sends, in any capitals
	 */
	public function hasVotedOnCraftLink(string $site): bool
	{
		if (!$this->CraftLink)
		{
			return false;
		}
		$votes = $this->getCraftLinkVoteRepo();
		$this->craftLinkSitesToday ??= $votes->sitesVotedToday($this->CraftLink->minecraft_uuid, $this->timezone ?: 'UTC');
		return in_array($votes->foldSite($site), $this->craftLinkSitesToday, true);
	}

	/** This member's votes this month, for their profile. */
	public function getCraftLinkVotesThisMonth(): int
	{
		return $this->CraftLink ? $this->getCraftLinkVoteRepo()->votesIn('month', $this->CraftLink->minecraft_uuid) : 0;
	}

	protected function getCraftLinkVoteRepo(): \MinecraftCitiesNetwork\craftlink\Repository\VoteRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:VoteRepository');
	}

	/** Whether this user may unlink their Minecraft account themselves. */
	public function canUnlinkCraftLink(&$error = null): bool
	{
		if (!$this->app()->options()->mcnCraftlinkAllowUnlink)
		{
			return false;
		}
		// Nobody may act on their own punishment, and without the link it would no longer be theirs.
		$isStaff = false;
		foreach (['liftPunishments', 'changePunishmentReason', 'changePunishmentEnd', 'handleAppeals'] AS $permission)
		{
			$isStaff = $isStaff || $this->hasPermission('mcnCraftlink', $permission);
		}
		/** @var \MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository $punishments */
		$punishments = $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		if ($isStaff && $this->CraftLink && $punishments->findActive($this->CraftLink->minecraft_uuid)->total())
		{
			$error = \XF::phrase('mcn_craftlink_unlink_punished_staff');
			return false;
		}
		return true;
	}

	/** Whether to link this member to their appeals: they have one, or an active punishment they could appeal. */
	public function hasCraftLinkAppeals(): bool
	{
		if (!$this->user_id)
		{
			return false;
		}
		/** @var \MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository $punishments */
		$punishments = $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		if ($this->app()->options()->mcnCraftlinkAppeals && $this->CraftLink && $punishments->findActive($this->CraftLink->minecraft_uuid)->total())
		{
			return true;
		}
		/** @var \MinecraftCitiesNetwork\craftlink\Repository\AppealRepository $appeals */
		$appeals = $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
		return (bool) $appeals->findForUser($this)->total();
	}

	/** How many appeals wait for staff, for the staff bar. 0 for anyone who doesn't handle them. */
	public function getCraftLinkAppealCount(): int
	{
		if (!$this->canHandleCraftLinkAppeals())
		{
			return 0;
		}
		/** @var \MinecraftCitiesNetwork\craftlink\Repository\AppealRepository $appeals */
		$appeals = $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
		return $appeals->findForStaff('open')->where('awaiting_staff', 1)->total();
	}

	/** Whether the visitor may see this member's punishments: their own, or anyone's with the portal's permission. */
	public function canViewCraftLinkHistory(): bool
	{
		$visitor = \XF::visitor();
		return $this->CraftLink && ($visitor->user_id === $this->user_id || $visitor->canViewCraftLinkPunishments());
	}

	/** Whether to show the visitor this member's Punishments tab. */
	public function hasCraftLinkHistory(): bool
	{
		if (!$this->canViewCraftLinkHistory())
		{
			return false;
		}
		/** @var \MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository $punishments */
		$punishments = $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		return $punishments->playerHasAny($this->CraftLink->minecraft_uuid);
	}

	/** Whether the visitor may ask the game servers to report this member's groups again: those who can edit the member. */
	public function canResyncCraftLink(): bool
	{
		return $this->CraftLink && $this->canEdit();
	}

	protected function _postDelete()
	{
		parent::_postDelete();

		// Links live in their own table, so they don't go with the user row. Releasing frees the
		// Minecraft account and tells the game servers; the user's groups went with the user.
		// A merged user is deleted the same way.
		/** @var \MinecraftCitiesNetwork\craftlink\Service\Linker $linker */
		$linker = $this->app()->service('MinecraftCitiesNetwork\craftlink:Linker');
		$linker->release($this);
	}
}
