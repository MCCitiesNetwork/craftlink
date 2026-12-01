<?php

namespace MinecraftCitiesNetwork\craftlink\Pub\Controller;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use MinecraftCitiesNetwork\craftlink\Service\Linker;
use XF\Mvc\ParameterBag;
use XF\Pub\Controller\AbstractController;

/** craftlink/link/<code>/: the page a player opens from /link to confirm the link. */
class Link extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertRegistrationRequired();

		if (!\XF::visitor()->hasPermission('mcnCraftlink', 'link'))
		{
			throw $this->exception($this->noPermission());
		}
	}

	public function actionIndex(ParameterBag $params)
	{
		$code = $this->assertUsableCode($params->code);

		return $this->view('MinecraftCitiesNetwork\craftlink:Link\Confirm', 'mcn_craftlink_link_confirm', [
			'code' => $code,
		]);
	}

	public function actionConfirm(ParameterBag $params)
	{
		$this->assertPostOnly();
		// The same checks again: someone may have linked this Minecraft account since the page loaded.
		$code = $this->assertUsableCode($params->code);

		$db = $this->app()->db();
		$db->beginTransaction();
		/** @var Linker $linker */
		$linker = $this->service('MinecraftCitiesNetwork\craftlink:Linker');
		$linker->link(\XF::visitor(), $code->minecraft_uuid, $code->minecraft_name, $code->api_key_id);
		$code->delete(true, false);
		$db->commit();

		return $this->message(\XF::phrase('mcn_craftlink_linked_message'));
	}

	protected function assertUsableCode($codeValue): LinkCode
	{
		/** @var LinkCode|null $code */
		$code = $this->em()->find('MinecraftCitiesNetwork\craftlink:LinkCode', (string) $codeValue);
		if (!$code || $code->isExpired())
		{
			throw $this->exception($this->error(\XF::phrase('mcn_craftlink_code_invalid')));
		}

		if ($this->em()->find('MinecraftCitiesNetwork\craftlink:Link', \XF::visitor()->user_id))
		{
			throw $this->exception($this->error(\XF::phrase('mcn_craftlink_already_linked_you')));
		}

		if ($this->em()->findOne('MinecraftCitiesNetwork\craftlink:Link', ['minecraft_uuid' => $code->minecraft_uuid]))
		{
			throw $this->exception($this->error(\XF::phrase('mcn_craftlink_already_linked_other')));
		}

		return $code;
	}
}
