<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * Something staff asked a game server to do to a punishment. The punishment's columns are a copy from
 * when they asked, so reason and end_date are the old values.
 *
 * @property int|null $action_id
 * @property int $job_id
 * @property int $appeal_id 0 when it doesn't accept an appeal
 * @property string $source
 * @property int $source_id
 * @property string $punishment_type
 * @property string $minecraft_uuid
 * @property string $minecraft_name
 * @property string $reason
 * @property int $start_date
 * @property int $end_date
 * @property string $action 'lift' or 'change'
 * @property string|null $new_reason null when not changed
 * @property int|null $new_end_date null when not changed, 0 for permanent
 * @property int $user_id
 * @property string $username
 * @property string $state 'pending', 'done', 'already', 'refused' or 'unconfirmed'
 * @property string $refusal
 * @property string $warnings joined by commas
 * @property int $api_key_id
 * @property int $create_date
 * @property int $expiry_date
 * @property int $finish_date
 *
 * @property-read \XF\Entity\User|null $User
 * @property-read Punishment|null $Punishment
 */
class Action extends Entity
{
	use PunishmentCopyTrait;

	/** Its state, 'unconfirmed' as soon as its time is over. */
	public function getState(): string
	{
		return $this->state === 'pending' && $this->expiry_date <= \XF::$time ? 'unconfirmed' : $this->state;
	}

	/** @return string[] what was left over after it was done */
	public function getWarnings(): array
	{
		return $this->warnings === '' ? [] : explode(',', $this->warnings);
	}

	/** For the alert about it, which goes only to who asked. */
	public function canView(&$error = null): bool
	{
		return $this->user_id && $this->user_id === \XF::visitor()->user_id;
	}

	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_action';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:Action';
		$structure->primaryKey = 'action_id';
		$structure->columns = [
			'action_id' => ['type' => self::UINT, 'autoIncrement' => true, 'nullable' => true],
			'job_id' => ['type' => self::UINT, 'default' => 0],
			'appeal_id' => ['type' => self::UINT, 'default' => 0],
		] + Punishment::copyColumns() + [
			'action' => ['type' => self::STR, 'allowedValues' => ['lift', 'change'], 'required' => true],
			'new_reason' => ['type' => self::STR, 'nullable' => true, 'default' => null],
			'new_end_date' => ['type' => self::UINT, 'nullable' => true, 'default' => null, 'max' => PHP_INT_MAX],
			'user_id' => ['type' => self::UINT, 'required' => true],
			'username' => ['type' => self::STR, 'maxLength' => 50, 'required' => true],
			'state' => ['type' => self::STR, 'default' => 'pending', 'allowedValues' => ['pending', 'done', 'already', 'refused', 'unconfirmed']],
			'refusal' => ['type' => self::STR, 'maxLength' => 20, 'default' => ''],
			'warnings' => ['type' => self::STR, 'maxLength' => 100, 'default' => ''],
			'api_key_id' => ['type' => self::UINT, 'default' => 0],
			'create_date' => ['type' => self::UINT, 'default' => \XF::$time],
			'expiry_date' => ['type' => self::UINT, 'required' => true],
			'finish_date' => ['type' => self::UINT, 'default' => 0],
		];
		$structure->relations = [
			'User' => [
				'entity' => 'XF:User',
				'type' => self::TO_ONE,
				'conditions' => 'user_id',
				'primary' => true,
			],
			'Punishment' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Punishment',
				'type' => self::TO_ONE,
				'conditions' => [['source', '=', '$source'], ['source_id', '=', '$source_id']],
			],
		];

		return $structure;
	}
}
