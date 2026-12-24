<?php

namespace MinecraftCitiesNetwork\craftlink\EmailStop;

use MinecraftCitiesNetwork\craftlink\Entity\Appeal as AppealEntity;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use XF\EmailStop\AbstractHandler;
use XF\Entity\User;

/** The link in an appeal's emails that stops them. */
class Appeal extends AbstractHandler
{
	public function getStopOneText(User $user, $contentId)
	{
		return $this->find($user, $contentId) ? \XF::phrase('mcn_craftlink_stop_appeal_emails') : null;
	}

	public function getStopAllText(User $user)
	{
		return \XF::phrase('mcn_craftlink_stop_all_appeal_emails');
	}

	public function stopOne(User $user, $contentId)
	{
		$appeal = $this->find($user, $contentId);
		if ($appeal)
		{
			$appeal->email = false;
			$appeal->saveIfChanged();
		}
	}

	public function stopAll(User $user)
	{
		\XF::db()->update(AppealRepository::TABLE, ['email' => 0], 'user_id = ?', $user->user_id);
	}

	protected function find(User $user, $contentId): ?AppealEntity
	{
		return \XF::em()->findOne('MinecraftCitiesNetwork\craftlink:Appeal', ['appeal_id' => (int) $contentId, 'user_id' => $user->user_id]);
	}
}
