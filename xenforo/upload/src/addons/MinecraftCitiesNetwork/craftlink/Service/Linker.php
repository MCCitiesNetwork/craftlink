<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use MinecraftCitiesNetwork\craftlink\Repository\LinkRepository;
use XF\Entity\User;
use XF\PrintableException;
use XF\Service\AbstractService;

/**
 * Links and unlinks accounts. Every change queues a job for the game servers in the same
 * transaction, so a link never exists without its job, or the reverse.
 */
class Linker extends AbstractService
{
	/**
	 * Uses a /link code: links the user to its Minecraft account and uses the code up, in one step.
	 *
	 * @param LinkCode|null $code null when no such code exists
	 * @throws PrintableException when the code can't be used by this user
	 */
	public function redeem(User $user, ?LinkCode $code): Link
	{
		$problem = $this->getLinkRepo()->codeProblem($code, $user->user_id);
		if ($problem)
		{
			throw new PrintableException(\XF::phrase($problem));
		}

		$db = $this->db();
		$db->beginTransaction();
		$link = $this->link($user, $code->minecraft_uuid, $code->minecraft_name, $code->api_key_id);
		$code->delete(true, false);
		$db->commit();

		return $link;
	}

	/**
	 * @param int $originApiKeyId the game server that issued the code; 0 lets any server run the job
	 */
	public function link(User $user, string $uuid, string $name, int $originApiKeyId): Link
	{
		$db = $this->db();
		$db->beginTransaction();

		/** @var Link $link */
		$link = $this->em()->create('MinecraftCitiesNetwork\craftlink:Link');
		$link->bulkSet([
			'user_id' => $user->user_id,
			'minecraft_uuid' => $uuid,
			'minecraft_name' => $name,
			'link_date' => \XF::$time,
		]);
		$link->save(true, false);
		$user->hydrateRelation('CraftLink', $link);
		$this->getJobRepo()->queue('linked', $uuid, $name, $this->payload($user), $originApiKeyId);

		$db->commit();
		return $link;
	}

	/**
	 * Sets the user's Minecraft account, as an admin does. The same account with a new name is only
	 * renamed; another account is a real relink, so the game servers hear of the unlink and the link.
	 */
	public function setAccount(User $user, string $uuid, string $name): void
	{
		$current = $user->CraftLink;
		if ($current && $current->minecraft_uuid === $uuid)
		{
			$current->minecraft_name = $name;
			$current->saveIfChanged();
			return;
		}

		$db = $this->db();
		$db->beginTransaction();
		$this->unlink($user);
		$this->link($user, $uuid, $name, 0);
		$db->commit();
	}

	/** A member, or an admin for them, unlinks: frees the Minecraft account and removes their synced groups. */
	public function unlink(User $user): void
	{
		if (!$user->CraftLink)
		{
			return;
		}

		$db = $this->db();
		$db->beginTransaction();
		// Before release(), which deletes the record of the groups sync applied.
		$this->getGroupSync()->forget($user);
		$this->release($user);
		$db->commit();
	}

	/**
	 * Frees the user's Minecraft account and tells the game servers, without touching their groups.
	 * Used directly when the user itself is deleted. Returns whether they were linked.
	 */
	public function release(User $user): bool
	{
		$link = $user->CraftLink;
		if (!$link)
		{
			return false;
		}

		$db = $this->db();
		$db->beginTransaction();
		$link->delete(true, false);
		$user->hydrateRelation('CraftLink', null);
		$this->getJobRepo()->queue('unlinked', $link->minecraft_uuid, $link->minecraft_name, $this->payload($user));
		$db->delete(GroupSync::REPORTED_TABLE, 'user_id = ?', $user->user_id);
		$db->commit();

		return true;
	}

	protected function payload(User $user): array
	{
		return ['forum_user_id' => $user->user_id, 'forum_username' => $user->username];
	}

	protected function getGroupSync(): GroupSync
	{
		return $this->service('MinecraftCitiesNetwork\craftlink:GroupSync');
	}

	protected function getJobRepo(): JobRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
	}

	protected function getLinkRepo(): LinkRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
	}
}
