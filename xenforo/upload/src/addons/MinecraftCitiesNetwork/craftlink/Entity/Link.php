<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * A forum account linked to a Minecraft account.
 *
 * @property int $user_id
 * @property string $minecraft_uuid
 * @property string $minecraft_name
 * @property int $link_date
 *
 * @property-read \XF\Entity\User|null $User
 * @property-read Voter|null $Voter null when the player has never voted
 */
class Link extends Entity
{
	/** The Minecraft name, or "Minecraft account" while it isn't known yet (an imported link before its first report). */
	public function getDisplayName()
	{
		return $this->minecraft_name !== '' ? $this->minecraft_name : \XF::phrase('mcn_craftlink_minecraft_account');
	}

	/** The head image address for templates, at the displayed size in pixels. */
	public function getHeadUrl(int $size): string
	{
		return \MinecraftCitiesNetwork\craftlink\Helper\MinecraftHead::url($this->minecraft_uuid, $size);
	}

	/** Null when not deported or the visitor may not know; 0 without an end date; else when it ends. */
	public function getDeportedUntil(): ?int
	{
		if (!\XF::visitor()->hasPermission('mcnCraftlink', 'viewDeportedNotice'))
		{
			return null;
		}
		/** @var \MinecraftCitiesNetwork\craftlink\Repository\PunishmentRepository $punishments */
		$punishments = $this->repository('MinecraftCitiesNetwork\craftlink:PunishmentRepository');
		return $punishments->deportedPlayers()[$this->minecraft_uuid] ?? null;
	}

	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_link';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:Link';
		$structure->primaryKey = 'user_id';
		$structure->columns = [
			'user_id' => ['type' => self::UINT, 'required' => true],
			'minecraft_uuid' => ['type' => self::STR, 'maxLength' => 36, 'required' => true],
			'minecraft_name' => ['type' => self::STR, 'maxLength' => 17, 'required' => true],
			'link_date' => ['type' => self::UINT, 'default' => \XF::$time],
		];
		$structure->relations = [
			'User' => [
				'entity' => 'XF:User',
				'type' => self::TO_ONE,
				'conditions' => 'user_id',
				'primary' => true,
			],
			'Voter' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Voter',
				'type' => self::TO_ONE,
				'conditions' => 'minecraft_uuid',
				'primary' => true,
			],
		];

		return $structure;
	}
}
