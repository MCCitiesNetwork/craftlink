<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

use MinecraftCitiesNetwork\craftlink\Repository\AppealRepository;
use XF\Mvc\Entity\Entity;
use XF\Mvc\Entity\Structure;

/**
 * A player's appeal against one punishment: a private conversation between a forum account and staff.
 * The punishment's columns are a copy from when it was opened.
 *
 * @property int|null $appeal_id
 * @property string $source
 * @property int $source_id
 * @property string $punishment_type
 * @property string $minecraft_uuid
 * @property string $minecraft_name
 * @property string $reason
 * @property int $start_date
 * @property int $end_date
 * @property int $user_id 0 when the member was deleted
 * @property string $username
 * @property string $state 'open', 'accepted' or 'denied'
 * @property string $outcome 'lifted' or 'changed' when accepted
 * @property int $create_date
 * @property int $last_message_date
 * @property bool $awaiting_staff whether the last message is the player's
 * @property int $decide_date 0 when not decided
 * @property int $decide_user_id
 * @property string $decide_username
 * @property bool $email false when the player stopped emails about it
 *
 * @property-read \XF\Entity\User|null $User
 * @property-read Punishment|null $Punishment
 * @property-read Action|null $Decision what a game server did to accept it
 */
class Appeal extends Entity
{
	use PunishmentCopyTrait;

	/** The forum account that made it, and staff who handle appeals. Nobody else, whoever has the Minecraft account now. */
	public function canView(&$error = null): bool
	{
		return $this->isOwner() || \XF::visitor()->user_id && \XF::visitor()->hasPermission('mcnCraftlink', 'handleAppeals');
	}

	/** Whether the visitor made it. A deleted member's has no account, which must not match a guest. */
	public function isOwner(): bool
	{
		return $this->user_id && $this->user_id === \XF::visitor()->user_id;
	}

	public function canReply(): bool
	{
		return $this->state === 'open' && !$this->isEnded() && ($this->isOwner() || $this->canHandle());
	}

	/** Whether the visitor may act on it as staff. Nobody handles an appeal about their own Minecraft account. */
	public function canHandle(): bool
	{
		return $this->getAppealRepo()->isHandler(\XF::visitor(), $this);
	}

	/** Accepting changes the punishment, so it needs a permission to do that in some way. */
	public function canAccept(): bool
	{
		$punishment = $this->Punishment;
		return $this->canDeny() && ($punishment->canLift() || $punishment->canChangeReason() || $punishment->canChangeEnd());
	}

	/** Not while a game server is still being asked, whose answer could accept it. */
	public function canDeny(): bool
	{
		return $this->state === 'open' && !$this->isEnded() && $this->canHandle() && !$this->Punishment->getPendingAction();
	}

	/** While it is undecided. A vote decides nothing, so a waiting game server doesn't matter. */
	public function canVote(): bool
	{
		return $this->state === 'open' && !$this->isEnded() && $this->canHandle();
	}

	public function canReopen(): bool
	{
		return $this->state === 'denied' && $this->Punishment && $this->Punishment->getState() === 'active' && $this->canHandle()
			&& !$this->getAppealRepo()->openFor($this->source, $this->source_id);
	}

	protected function getAppealRepo(): AppealRepository
	{
		return $this->repository('MinecraftCitiesNetwork\craftlink:AppealRepository');
	}

	/** Whether it is undecided but its punishment is over, or gone. */
	public function isEnded(): bool
	{
		return $this->state === 'open' && !($this->Punishment && $this->Punishment->getState() === 'active');
	}

	/** 'open', 'ended', 'accepted' or 'denied'. */
	public function getState(): string
	{
		return $this->isEnded() ? 'ended' : $this->state;
	}

	/** The author's name, or "Staff" to those who may not see staff names. */
	public function getAuthorName(AppealMessage $message)
	{
		return $this->canViewAuthor($message) ? $message->username : \XF::phrase('mcn_craftlink_staff');
	}

	public function canViewAuthor(AppealMessage $message): bool
	{
		$visitor = \XF::visitor();
		return !$message->is_staff || $visitor->canViewCraftLinkPunishmentStaff()
			|| $visitor->user_id && $visitor->user_id === $message->user_id;
	}

	public static function getStructure(Structure $structure)
	{
		$structure->table = 'xf_mcn_craftlink_appeal';
		$structure->shortName = 'MinecraftCitiesNetwork\craftlink:Appeal';
		$structure->primaryKey = 'appeal_id';
		$structure->columns = [
			'appeal_id' => ['type' => self::UINT, 'autoIncrement' => true, 'nullable' => true],
		] + Punishment::copyColumns() + [
			'user_id' => ['type' => self::UINT, 'required' => true],
			'username' => ['type' => self::STR, 'maxLength' => 50, 'required' => true],
			'state' => ['type' => self::STR, 'default' => 'open', 'allowedValues' => ['open', 'accepted', 'denied']],
			'outcome' => ['type' => self::STR, 'default' => '', 'allowedValues' => ['', 'lifted', 'changed']],
			'create_date' => ['type' => self::UINT, 'default' => \XF::$time],
			'last_message_date' => ['type' => self::UINT, 'default' => \XF::$time],
			'awaiting_staff' => ['type' => self::BOOL, 'default' => true],
			'decide_date' => ['type' => self::UINT, 'default' => 0],
			'decide_user_id' => ['type' => self::UINT, 'default' => 0],
			'decide_username' => ['type' => self::STR, 'maxLength' => 50, 'default' => ''],
			'email' => ['type' => self::BOOL, 'default' => true],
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
			'Decision' => [
				'entity' => 'MinecraftCitiesNetwork\craftlink:Action',
				'type' => self::TO_ONE,
				'conditions' => [['appeal_id', '=', '$appeal_id'], ['state', '=', 'done']],
			],
		];

		return $structure;
	}
}
