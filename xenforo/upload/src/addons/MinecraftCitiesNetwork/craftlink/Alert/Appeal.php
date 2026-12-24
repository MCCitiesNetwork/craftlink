<?php

namespace MinecraftCitiesNetwork\craftlink\Alert;

use XF\Alert\AbstractHandler;

/** Tells a player that staff answered or decided their appeal, and staff that the player answered. */
class Appeal extends AbstractHandler
{
	public function getEntityWith()
	{
		return ['Punishment'];
	}
}
