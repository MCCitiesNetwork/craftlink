<?php

namespace MinecraftCitiesNetwork\craftlink\Alert;

use XF\Alert\AbstractHandler;

/** Tells staff what became of something they asked a game server to do, when it needs their attention. */
class Action extends AbstractHandler
{
	public function getEntityWith()
	{
		return ['Punishment'];
	}
}
