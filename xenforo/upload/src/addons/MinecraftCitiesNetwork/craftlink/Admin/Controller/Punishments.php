<?php

namespace MinecraftCitiesNetwork\craftlink\Admin\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository;
use MinecraftCitiesNetwork\craftlink\Repository\PunishmentSyncRepository;
use XF\Admin\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** craftlink-punishments/: shows which game server syncs punishments, and has all of them read again. */
class Punishments extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertAdminPermission('rebuildCache');
	}

	public function actionIndex()
	{
		$sync = $this->syncRepository()->state(PunishmentRepository::SOURCES[0]);

		return $this->view('MinecraftCitiesNetwork\craftlink:Punishments', 'mcn_craftlink_punishments', [
			'sync' => $sync,
			// Null when the key was deleted since
			'apiKey' => $sync ? $this->em()->find('XF:ApiKey', $sync['api_key_id']) : null,
			'lastSync' => $sync ? $sync['lease_until'] - PunishmentSyncRepository::LEASE_SECONDS : 0,
		]);
	}

	public function actionRun()
	{
		$this->assertPostOnly();
		$this->syncRepository()->restartRead(PunishmentRepository::SOURCES[0]);

		return $this->redirect($this->buildLink('craftlink-punishments'));
	}

	protected function syncRepository(): PunishmentSyncRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentSyncRepository');
	}
}
