<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * One message in an appeal: plain text, or the answers to the form it was opened with.
 *
 * @property int|null $message_id
 * @property int $appeal_id
 * @property int $user_id
 * @property string $username
 * @property bool $is_staff false when the player wrote it
 * @property string $message
 * @property array $answers {question, answer, files?}[], empty for a plain message
 * @property int $attach_count
 * @property int $message_date
 *
 * @property-read Appeal|null $Appeal
 * @property-read \XF\Mvc\Entity\AbstractCollection<\XF\Entity\Attachment> $Attachments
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
			'message' => ['type' => self::STR, 'default' => ''],
			'answers' => ['type' => self::JSON_ARRAY, 'default' => [], 'nullable' => true],
			'attach_count' => ['type' => self::UINT, 'default' => 0],
			'message_date' => ['type' => self::UINT, 'default' => \XF::$time],
		];
		$structure->relations = [
			'Appeal' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Appeal',
				'type' => self::TO_ONE,
				'conditions' => 'appeal_id',
				'primary' => true,
			],
			'Attachments' => [
				'entity' => 'XF:Attachment',
				'type' => self::TO_MANY,
				'conditions' => [['content_type', '=', 'mcn_craftlink_message'], ['content_id', '=', '$message_id']],
				'with' => 'Data',
				'order' => 'attach_date',
			],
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
