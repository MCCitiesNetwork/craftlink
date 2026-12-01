<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use XF\Mvc\Entity\Repository;

/** Links and link codes, and the rules for using a code. */
class LinkRepository extends Repository
{
	public function findByUuid(string $uuid): ?Link
	{
		return $this->finder('MinecraftCitiesNetwork\craftlink:Link')
			->where('minecraft_uuid', $uuid)
			->with('User')
			->fetchOne();
	}

	public function findCode(string $code): ?LinkCode
	{
		return $code === '' ? null : $this->em->find('MinecraftCitiesNetwork\craftlink:LinkCode', $code);
	}

	/**
	 * Why the code can't be used, as a phrase name, or null when it can.
	 *
	 * @param int $userId the visitor, or 0 for someone not logged in or not registered yet
	 */
	public function codeProblem(?LinkCode $code, int $userId): ?string
	{
		if (!$code || $code->isExpired())
		{
			return 'mcn_craftlink_code_invalid';
		}
		if ($userId && $this->em->find('MinecraftCitiesNetwork\craftlink:Link', $userId))
		{
			return 'mcn_craftlink_already_linked_you';
		}
		if ($this->findByUuid($code->minecraft_uuid))
		{
			return 'mcn_craftlink_already_linked_other';
		}
		return null;
	}

	/** The code if it can still be used by someone not yet registered, else null. */
	public function usableCodeForGuest(string $code): ?LinkCode
	{
		$linkCode = $this->findCode($code);
		return $this->codeProblem($linkCode, 0) ? null : $linkCode;
	}
}
