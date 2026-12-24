<?php

namespace MinecraftCitiesNetwork\craftlink\Entity;

/** For entities that point to a punishment and keep a copy of it, because its own row can be deleted. */
trait PunishmentCopyTrait
{
	/** The punishment as it is now, or as it was when its own row is gone. */
	public function getShownPunishment(): Punishment
	{
		return $this->Punishment ?: $this->getCopiedPunishment();
	}

	/** The punishment as it was then. */
	public function getCopiedPunishment(): Punishment
	{
		/** @var Punishment $copy */
		$copy = $this->em()->create('MinecraftCitiesNetwork\craftlink:Punishment');
		foreach (array_keys(Punishment::copyColumns()) AS $column)
		{
			$copy->setTrusted($column, $this->get($column));
		}
		return $copy;
	}
}
