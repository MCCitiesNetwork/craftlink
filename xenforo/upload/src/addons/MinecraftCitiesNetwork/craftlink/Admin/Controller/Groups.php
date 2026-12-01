<?php

namespace MinecraftCitiesNetwork\craftlink\Admin\Controller;

use MinecraftCitiesNetwork\craftlink\Repository\JobRepository;
use MinecraftCitiesNetwork\craftlink\Repository\MappingRepository;
use XF\Admin\Controller\AbstractController;
use XF\Mvc\ParameterBag;

/** craftlink-groups/: LuckPerms group and track -> forum group mappings. */
class Groups extends AbstractController
{
	protected function preDispatchController($action, ParameterBag $params)
	{
		$this->assertAdminPermission('userGroup');
	}

	public function actionIndex()
	{
		$titles = $this->userGroupTitles();
		$mappings = array_map(function (array $mapping) use ($titles)
		{
			$mapping['groups'] = array_map(function ($id) use ($titles)
			{
				return ['id' => $id, 'title' => $titles[$id] ?? null];
			}, $mapping['user_group_ids']);
			return $mapping;
		}, $this->getMappingRepo()->all());

		return $this->view('MinecraftCitiesNetwork\craftlink:Groups', 'mcn_craftlink_groups', [
			'mappings' => $mappings,
		]);
	}

	public function actionAdd()
	{
		return $this->editView('group', '', []);
	}

	public function actionEdit()
	{
		[$type, $name] = $this->sourceFromInput();
		return $this->editView($type, $name, $this->getMappingRepo()->groupIdsFor($type, $name));
	}

	public function actionSave()
	{
		$this->assertPostOnly();

		$type = $this->filter('source_type', 'str');
		$name = strtolower(trim($this->filter('source_name', 'str')));
		$userGroupIds = $this->filter('user_group_ids', 'array-uint');
		if (!in_array($type, MappingRepository::TYPES, true) || $name === '' || strlen($name) > 64)
		{
			return $this->error(\XF::phrase('mcn_craftlink_mapping_needs_name'));
		}
		if (!$userGroupIds)
		{
			return $this->error(\XF::phrase('mcn_craftlink_mapping_needs_group'));
		}

		$originalType = $this->filter('original_type', 'str');
		$originalName = $this->filter('original_name', 'str');
		$original = $originalName !== '' ? ['type' => $originalType, 'name' => $originalName] : null;

		$repo = $this->getMappingRepo();
		$released = $repo->replace($type, $name, $userGroupIds, $original);
		$repo->recomputeAll($released);

		return $this->redirect($this->buildLink('craftlink-groups'));
	}

	public function actionDelete()
	{
		[$type, $name] = $this->sourceFromInput();
		if (!$this->isPost())
		{
			return $this->view('MinecraftCitiesNetwork\craftlink:Groups\Delete', 'mcn_craftlink_group_delete', [
				'type' => $type,
				'name' => $name,
			]);
		}

		$repo = $this->getMappingRepo();
		$repo->recomputeAll($repo->remove($type, $name));

		return $this->redirect($this->buildLink('craftlink-groups'));
	}

	public function actionResync()
	{
		if (!$this->isPost())
		{
			return $this->view('MinecraftCitiesNetwork\craftlink:Groups\Resync', 'mcn_craftlink_resync', [
				'linkCount' => (int) $this->app()->db()->fetchOne('SELECT COUNT(*) FROM xf_mcn_craftlink_link'),
			]);
		}

		/** @var JobRepository $jobs */
		$jobs = $this->repository('MinecraftCitiesNetwork\craftlink:JobRepository');
		foreach ($this->app()->db()->fetchAll('SELECT minecraft_uuid, minecraft_name FROM xf_mcn_craftlink_link') AS $link)
		{
			$jobs->queue('resync', $link['minecraft_uuid'], $link['minecraft_name'], []);
		}

		return $this->redirect($this->buildLink('craftlink-groups'));
	}

	protected function editView(string $type, string $name, array $selected)
	{
		return $this->view('MinecraftCitiesNetwork\craftlink:Groups\Edit', 'mcn_craftlink_group_edit', [
			'type' => $type,
			'name' => $name,
			'selected' => $selected,
			'userGroups' => $this->userGroupTitles(),
		]);
	}

	protected function sourceFromInput(): array
	{
		$type = $this->filter('type', 'str');
		$name = $this->filter('name', 'str');
		if (!in_array($type, MappingRepository::TYPES, true) || $name === '')
		{
			throw $this->exception($this->notFound());
		}
		return [$type, $name];
	}

	protected function userGroupTitles(): array
	{
		return $this->finder('XF:UserGroup')->order('title')->fetch()->pluckNamed('title', 'user_group_id');
	}

	protected function getMappingRepo(): MappingRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:MappingRepository');
	}
}
