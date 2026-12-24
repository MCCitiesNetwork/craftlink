<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftHead;
use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * A punishment a game server sent. It belongs to the Minecraft account, linked or not.
 *
 * @property int|null $punishment_id
 * @property string $source
 * @property int $source_id
 * @property string $punishment_type
 * @property string $minecraft_uuid
 * @property string $minecraft_name
 * @property string $reason
 * @property string $staff_uuid
 * @property string $staff_name
 * @property int $start_date
 * @property int $end_date 0 when permanent
 * @property bool $is_lifted
 * @property int $lifted_date 0 when not known
 * @property string $lifted_by_uuid
 * @property string $lifted_by_name
 * @property int $report_date
 *
 * @property-read Link|null $Link
 */
class Punishment extends Entity
{
	/** 'lifted', 'expired' or 'active', or '' for a kick, which is over at once. PunishmentRepository::applyFilters() matches this. */
	public function getState(): string
	{
		if ($this->punishment_type === 'kick')
		{
			return '';
		}
		if ($this->is_lifted)
		{
			return 'lifted';
		}
		return $this->end_date && $this->end_date <= \XF::$time ? 'expired' : 'active';
	}

	/** The name in the punishment, else the linked account's, else "Unknown player". */
	public function getPlayerName()
	{
		if ($this->minecraft_name !== '')
		{
			return $this->minecraft_name;
		}
		return $this->Link && $this->Link->minecraft_name !== '' ? $this->Link->minecraft_name : \XF::phrase('mcn_craftlink_unknown_player');
	}

	/** The head image address for templates, at the displayed size in pixels. */
	public function getHeadUrl(int $size): string
	{
		return MinecraftHead::url($this->minecraft_uuid, $size);
	}

	/** How long it was given for, such as "7 days": '' for a kick, or "Permanent". */
	public function getLength()
	{
		if ($this->punishment_type === 'kick')
		{
			return '';
		}
		if (!$this->end_date)
		{
			return \XF::phrase('mcn_craftlink_permanent');
		}

		// To the nearest minute, because an end can be a second or two short of what staff typed.
		$minutes = max(1, (int) round(($this->end_date - $this->start_date) / 60));
		if ($minutes % 1440 === 0 || $minutes >= 2 * 1440 && $minutes % 60 !== 0)
		{
			$days = (int) round($minutes / 1440);
			return $days === 1 ? \XF::phrase('mcn_craftlink_length_day') : \XF::phrase('mcn_craftlink_length_days', ['count' => $days]);
		}
		if ($minutes % 60 === 0 || $minutes >= 120)
		{
			$hours = (int) round($minutes / 60);
			return $hours === 1 ? \XF::phrase('mcn_craftlink_length_hour') : \XF::phrase('mcn_craftlink_length_hours', ['count' => $hours]);
		}
		return $minutes === 1 ? \XF::phrase('mcn_craftlink_length_minute') : \XF::phrase('mcn_craftlink_length_minutes', ['count' => $minutes]);
	}

	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_punishment';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:Punishment';
		$structure->primaryKey = 'punishment_id';
		$structure->columns = [
			'punishment_id' => ['type' => self::UINT, 'autoIncrement' => true, 'nullable' => true],
			'source' => ['type' => self::STR, 'maxLength' => 20],
			'source_id' => ['type' => self::UINT],
			'punishment_type' => ['type' => self::STR, 'maxLength' => 11],
			'minecraft_uuid' => ['type' => self::STR, 'maxLength' => 36, 'default' => ''],
			'minecraft_name' => ['type' => self::STR, 'maxLength' => 17, 'default' => ''],
			'reason' => ['type' => self::STR, 'default' => ''],
			'staff_uuid' => ['type' => self::STR, 'maxLength' => 36, 'default' => ''],
			'staff_name' => ['type' => self::STR, 'maxLength' => 17, 'default' => ''],
			'start_date' => ['type' => self::UINT, 'default' => 0],
			'end_date' => ['type' => self::UINT, 'default' => 0],
			'is_lifted' => ['type' => self::BOOL, 'default' => false],
			'lifted_date' => ['type' => self::UINT, 'default' => 0],
			'lifted_by_uuid' => ['type' => self::STR, 'maxLength' => 36, 'default' => ''],
			'lifted_by_name' => ['type' => self::STR, 'maxLength' => 17, 'default' => ''],
			'report_date' => ['type' => self::UINT, 'default' => 0],
		];
		$structure->relations = [
			'Link' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Link',
				'type' => self::TO_ONE,
				'conditions' => 'minecraft_uuid',
			],
		];

		return $structure;
	}
}
