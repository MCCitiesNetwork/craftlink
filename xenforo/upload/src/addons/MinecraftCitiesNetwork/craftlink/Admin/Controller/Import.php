<?php

namespace MinecraftCitiesNetwork\craftlink\Admin\Controller;

use MinecraftCitiesNetwork\craftlink\Service\LinkImporter;
use XF\Admin\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** craftlink-import/: imports links from the old MineSync add-on and shows the last report. */
class Import extends AbstractController
{
	public const JOB_ID = 'mcnCraftlinkImport';

	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertAdminPermission('import');
	}

	public function actionIndex()
	{
		return $this->view('MinecraftCitiesNetwork\craftlink:Import', 'mcn_craftlink_import', [
			'hasOldData' => LinkImporter::hasOldData(),
			'report' => \XF::registry()->get(LinkImporter::REPORT_KEY),
		]);
	}

	public function actionRun()
	{
		$this->assertPostOnly();
		if (!LinkImporter::hasOldData())
		{
			return $this->error(\XF::phrase('mcn_craftlink_import_nothing'));
		}

		$this->app->jobManager()->enqueueUnique(self::JOB_ID, 'MinecraftCitiesNetwork\craftlink:ImportLinks', [], true);

		$reply = $this->redirect($this->buildLink('tools/run-job', null, [
			'only' => self::JOB_ID,
			'_xfRedirect' => $this->buildLink('craftlink-import'),
		]));
		$reply->setPageParam('skipManualJobRun', true);
		return $reply;
	}
}
