<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * What one staff member thinks should happen to an appeal. It decides nothing.
 *
 * @property int|null $vote_id
 * @property int $appeal_id
 * @property int $user_id 0 when the member was deleted
 * @property string $username
 * @property bool $is_for
 * @property int $vote_date
 *
 * @property-read \XF\Entity\User|null $User
 */
class AppealVote extends Entity
{
	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_appeal_vote';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:AppealVote';
		$structure->primaryKey = 'vote_id';
		$structure->columns = [
			'vote_id' => ['type' => self::UINT, 'autoIncrement' => true, 'nullable' => true],
			'appeal_id' => ['type' => self::UINT, 'required' => true],
			'user_id' => ['type' => self::UINT, 'required' => true],
			'username' => ['type' => self::STR, 'maxLength' => 50, 'required' => true],
			'is_for' => ['type' => self::BOOL, 'required' => true],
			'vote_date' => ['type' => self::UINT, 'default' => \XF::$time],
		];
		$structure->relations = [
			'User' => [
				'entity' => 'XF:User',
				'type' => self::TO_ONE,
				'conditions' => 'user_id',
				'primary' => true,
			],
		];

		return $structure;
	}
}
