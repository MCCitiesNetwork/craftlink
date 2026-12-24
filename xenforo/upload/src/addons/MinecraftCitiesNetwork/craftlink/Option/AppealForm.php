<?php

namespace MinecraftCitiesNetwork\craftlink\Option;

use XF\Entity\Option;
use XF\Option\AbstractOption;

/** Chooses the form from Advanced Forms that appeals are written with. */
class AppealForm extends AbstractOption
{
	public static function renderOption(Option $option, array $htmlParams)
	{
		if (!\XF::isAddOnActive('Snog/Forms'))
		{
			// Not shown, but kept for when the other add-on is back.
			return $htmlParams['listedHtml'] . static::getTemplater()->formHiddenVal($htmlParams['inputName'], $option->option_value);
		}
		$forms = \XF::finder('Snog\Forms:Form')->order('position')->fetch()->pluckNamed('position', 'posid');
		return static::getSelectRow($option, $htmlParams, [0 => \XF::phrase('mcn_craftlink_appeal_form_none')] + $forms);
	}

	public static function verifyOption(&$value, Option $option)
	{
		if ($option->isInsert() || !$value || !\XF::isAddOnActive('Snog/Forms'))
		{
			return true;
		}
		$left = \XF::service('MinecraftCitiesNetwork\craftlink:AppealForm')->unsupported((int) $value);
		if ($left)
		{
			$option->error(\XF::phrase('mcn_craftlink_appeal_form_unsupported', ['questions' => implode(', ', $left)]), $option->option_id);
			return false;
		}
		return true;
	}
}
