<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use MinecraftCitiesNetwork\craftlink\Entity\Link;
use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;

use XF\Entity\User;
use XF\Service\AbstractService;

/**
 * Links and unlinks accounts. Every change queues a job for the game servers in the same
 * transaction, so a link never exists without its job, or the reverse.
 */
class Linker extends AbstractService
{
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
		$this->getJobRepo()->queue('linked', $uuid, $name, $this->payload($user), $originApiKeyId);

		$db->commit();
		return $link;
	}

	public function unlink(User $user): void
	{
		/** @var Link|null $link */
		$link = $this->em()->find('MinecraftCitiesNetwork\craftlink:Link', $user->user_id);
		if (!$link)
		{
			return;
		}

		$db = $this->db();
		$db->beginTransaction();
		$link->delete(true, false);
		$this->getJobRepo()->queue('unlinked', $link->minecraft_uuid, $link->minecraft_name, $this->payload($user));
		// Removes every mapped forum group the link gave them.
		/** @var GroupSync $groupSync */
		$groupSync = $this->service('MinecraftCitiesNetwork\\craftlink:GroupSync');
		$groupSync->forget($user);
		$db->commit();
	}

	protected function payload(User $user): array
	{
		return ['forum_user_id' => $user->user_id, 'forum_username' => $user->username];
	}

	protected function getJobRepo(): JobRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
	}
}
