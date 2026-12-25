<?php

namespace MinecraftCitiesNetwork\craftlink\ControllerPlugin;

use MinecraftCitiesNetwork\craftlink\Entity\Punishment;
use XF\ControllerPlugin\AbstractPlugin;
use XF\Mvc\Reply\Exception;

/** Reads the fields of mcn_craftlink_punishment_macros::change_fields. */
class PunishmentChangePlugin extends AbstractPlugin
{
	/**
	 * The new values of the fields that were shown and altered, as ActionRepository takes them.
	 *
	 * @return array{reason?: string, end_date?: int}
	 * @throws Exception when the punishment is no longer as the form showed it
	 */
	public function input(Punishment $punishment): array
	{
		$input = $this->filter([
			'reason' => '?str',
			'ends' => '?str',
			'end_date' => 'str',
			'old_reason' => 'str',
			'old_end_date' => 'uint',
		]);
		$changes = [];

		if ($input['reason'] !== null)
		{
			$this->assertUnchanged($input['old_reason'] === sha1($punishment->reason));
			// A text field drops line breaks and outer spaces, which isn't a change by staff.
			if ($input['reason'] !== $this->asShown($punishment->reason))
			{
				$changes['reason'] = $input['reason'];
			}
		}
		if ($input['ends'] !== null)
		{
			$this->assertUnchanged($input['old_end_date'] === $punishment->end_date);
			$end = $input['ends'] === 'permanent' ? 0 : $this->request->filter('end_date', 'datetime');
			if ($input['ends'] !== 'permanent' && !$end)
			{
				throw $this->exception($this->error(\XF::phrase('mcn_craftlink_action_end_past')));
			}
			// The field shows whole minutes, so the same minute means it was left alone.
			if (intdiv($end, 60) !== intdiv($punishment->end_date, 60))
			{
				$changes['end_date'] = $end;
			}
		}

		return $changes;
	}

	/** The reason as a text field sends it back when nobody touches it. */
	public function asShown(string $reason): string
	{
		return trim($this->app()->inputFilterer()->filter(str_replace(["\r", "\n"], '', $reason), 'str'));
	}

	protected function assertUnchanged(bool $unchanged): void
	{
		if (!$unchanged)
		{
			throw $this->exception($this->error(\XF::phrase('mcn_craftlink_refusal_changed_since')));
		}
	}
}
