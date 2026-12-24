<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * One message in an appeal, as plain text.
 *
 * @property int|null $message_id
 * @property int $appeal_id
 * @property int $user_id
 * @property string $username
 * @property bool $is_staff false when the player wrote it
 * @property string $message
 * @property int $message_date
 *
 * @property-read \XF\Entity\User|null $User
 */
class AppealMessage extends Entity
{
	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_appeal_message';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:AppealMessage';
		$structure->primaryKey = 'message_id';
		$structure->columns = [
			'message_id' => ['type' => self::UINT, 'autoIncrement' => true, 'nullable' => true],
			'appeal_id' => ['type' => self::UINT, 'required' => true],
			'user_id' => ['type' => self::UINT, 'required' => true],
			'username' => ['type' => self::STR, 'maxLength' => 50, 'required' => true],
			'is_staff' => ['type' => self::BOOL, 'default' => false],
			'message' => ['type' => self::STR, 'required' => true],
			'message_date' => ['type' => self::UINT, 'default' => \XF::$time],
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
