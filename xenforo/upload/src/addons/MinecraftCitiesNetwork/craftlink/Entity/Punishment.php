<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftHead;
use MinecraftCitiesNetwork\craftlink\Repository\ActionRepository;
use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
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
 * @property int $lifted_by_user_id the forum account that lifted it, 0 when it wasn't lifted from the forum
 * @property string $lifted_by_username
 *
 * @property-read Action|null $PendingAction
 * @property-read \XF\Entity\User|null $LiftedBy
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

	/** Whether the visitor may ask for it to be lifted. A game server does it, so it can still be refused. */
	public function canLift(): bool
	{
		return $this->canAct('liftPunishments');
	}

	public function canChangeReason(): bool
	{
		return $this->canAct('changePunishmentReason');
	}

	public function canChangeEnd(): bool
	{
		return $this->canAct('changePunishmentEnd');
	}

	protected function canAct(string $permission): bool
	{
		$visitor = \XF::visitor();
		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		return $this->punishment_id && $visitor->hasPermission('mcnCraftlink', $permission) && $this->getState() === 'active' && !$actions->isOwn($visitor, $this);
	}

	/** Whether it is on the visitor's own Minecraft account. */
	public function isOwn(): bool
	{
		/** @var ActionRepository $actions */
		$actions = $this->repository('MinecraftCitiesNetwork\craftlink:ActionRepository');
		return $actions->isOwn(\XF::visitor(), $this);
	}

	/** Whether the visitor, whose punishment this is or who has a ban screen's code for it, can appeal it now. */
	public function canAppeal(?LinkCode $code = null): bool
	{
		return $this->getAppealRepo()->problem(\XF::visitor(), $this, $code) === null;
	}

	/** Whether appeals are written with a form, which needs a page of its own. */
	public function hasAppealForm(): bool
	{
		return $this->app()->service('MinecraftCitiesNetwork\craftlink:AppealForm')->current() !== null;
	}

	public function getOpenAppeal(): ?Appeal
	{
		return $this->getAppealRepo()->openFor($this->source, $this->source_id);
	}

	/** When it can be appealed again after a decision, 0 when it isn't waiting for that. */
	public function getNextAppealDate(): int
	{
		return $this->getAppealRepo()->nextDate($this->source, $this->source_id);
	}

	protected function getAppealRepo(): AppealRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
	}

	/** What staff asked for that no server has answered yet, or null. */
	public function getPendingAction(): ?Action
	{
		$action = $this->PendingAction;
		return $action && $action->expiry_date > \XF::$time ? $action : null;
	}

	/** Tells whether the reason is still the one a form was opened with, however long it is. */
	public function getReasonHash(): string
	{
		return sha1($this->reason);
	}

	/** Which punishment it is and how it is now, for rows that must outlive this one. */
	public function getCopy(): array
	{
		return array_intersect_key($this->toArray(false), self::copyColumns());
	}

	/** The columns of getCopy(), for the entities that keep one. */
	public static function copyColumns(): array
	{
		return [
			'source' => ['type' => self::STR, 'maxLength' => 20, 'required' => true],
			'source_id' => ['type' => self::UINT, 'required' => true, 'max' => PHP_INT_MAX],
			'punishment_type' => ['type' => self::STR, 'maxLength' => 11, 'required' => true],
			'minecraft_uuid' => ['type' => self::STR, 'maxLength' => 36, 'default' => ''],
			'minecraft_name' => ['type' => self::STR, 'maxLength' => 17, 'default' => ''],
			'reason' => ['type' => self::STR, 'default' => ''],
			'start_date' => ['type' => self::UINT, 'default' => 0],
			// A 100-year ban ends after 2106, where XenForo's own limit is
			'end_date' => ['type' => self::UINT, 'default' => 0, 'max' => PHP_INT_MAX],
		];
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
			'lifted_by_user_id' => ['type' => self::UINT, 'default' => 0],
			'lifted_by_username' => ['type' => self::STR, 'maxLength' => 50, 'default' => ''],
		];
		$structure->relations = [
			'Link' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Link',
				'type' => self::TO_ONE,
				'conditions' => 'minecraft_uuid',
			],
			'PendingAction' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Action',
				'type' => self::TO_ONE,
				'conditions' => [['source', '=', '$source'], ['source_id', '=', '$source_id'], ['state', '=', 'pending']],
			],
			'LiftedBy' => [
				'entity' => 'XF:User',
				'type' => self::TO_ONE,
				'conditions' => [['user_id', '=', '$lifted_by_user_id']],
				'primary' => true,
			],
		];

		return $structure;
	}
}
