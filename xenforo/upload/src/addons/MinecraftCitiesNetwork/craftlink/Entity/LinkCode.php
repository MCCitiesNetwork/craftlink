<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * A one-time code a player got from /link.
 *
 * @property string $code
 * @property string $minecraft_uuid
 * @property string $minecraft_name
 * @property int $api_key_id the key of the game server that asked
 * @property int $expiry_date
 */
class LinkCode extends Entity
{
	public function isExpired(): bool
	{
		return $this->expiry_date < \XF::$time;
	}

	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_link_code';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:LinkCode';
		$structure->primaryKey = 'code';
		$structure->columns = [
			'code' => ['type' => self::STR, 'maxLength' => 32, 'required' => true],
			'minecraft_uuid' => ['type' => self::STR, 'maxLength' => 36, 'required' => true],
			'minecraft_name' => ['type' => self::STR, 'maxLength' => 17, 'required' => true],
			'api_key_id' => ['type' => self::UINT, 'default' => 0],
			'expiry_date' => ['type' => self::UINT, 'required' => true],
		];

		return $structure;
	}
}
