<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * A player who has voted. Written only by VoteRepository, in SQL.
 *
 * @property string $minecraft_uuid
 * @property string $minecraft_name
 * @property int $vote_count
 * @property int $recent_count votes in the last 30 days, counted again each hour
 */
class Voter extends Entity
{
	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_voter';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:Voter';
		$structure->primaryKey = 'minecraft_uuid';
		$structure->columns = [
			'minecraft_uuid' => ['type' => self::STR, 'maxLength' => 36, 'required' => true],
			'minecraft_name' => ['type' => self::STR, 'maxLength' => 17, 'required' => true],
			'vote_count' => ['type' => self::UINT, 'default' => 0],
			'recent_count' => ['type' => self::UINT, 'default' => 0],
		];

		return $structure;
	}
}
