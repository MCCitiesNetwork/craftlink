<?php

namespace MinecraftCitiesNetwork\craftlink\Service;

use XF\Html\Renderer\BbCode;
use XF\Mvc\Entity\Entity;
use XF\Service\AbstractService;

/**
 * The form from Advanced Forms that an appeal is written with. Only its questions are used: what the
 * form itself would do with the answers never happens. No Advanced Forms class is named here, because
 * it may not be installed.
 */
class AppealForm extends AbstractService
{
	public const MAX_ANSWER = 5000;
	/** They choose where a form's thread goes, or what it costs. */
	private const UNSUPPORTED = ['forum_select', 'thread_prefix', 'billable_row', 'billable_row_total'];

	/** The chosen form, or null when an appeal has one text field instead. */
	public function current(): ?Entity
	{
		$formId = (int) \XF::options()->mcnCraftlinkAppealForm;
		if (!$formId || !\XF::isAddOnActive('Snog/Forms'))
		{
			return null;
		}
		$form = $this->em()->find('Snog\Forms:Form', $formId);
		return $form && array_filter($this->questions($form), $this->isAnswered(...)) ? $form : null;
	}

	/** @return Entity[] the questions that can be used here, by ID, in order */
	public function questions(Entity $form): array
	{
		return array_filter($this->allQuestions($form->posid), fn(Entity $question) => !in_array($question->type, self::UNSUPPORTED, true));
	}

	/** What the form's templates need to show follow-up questions. */
	public function followUps(array $questions): array
	{
		$repo = $this->repository('Snog\Forms:Question');
		$followUps = [];
		foreach ($questions AS $id => $question)
		{
			if ($question->hasconditional)
			{
				$followUps[$id] = $repo->getQuestionConditionals($question, $questions);
			}
		}
		return $followUps;
	}

	public function takesFiles(Entity $form): bool
	{
		return (bool) array_filter($this->questions($form), fn(Entity $question) => $question->type === 'file_upload');
	}

	/** @return string[] the wording of the questions that can't be used here */
	public function unsupported(int $formId): array
	{
		$left = array_filter($this->allQuestions($formId), fn(Entity $question) => in_array($question->type, self::UNSUPPORTED, true));
		return array_values(array_map($this->wording(...), $left));
	}

	/**
	 * The answers as they are kept. A follow-up question that wasn't due is ignored, whatever was sent.
	 *
	 * @param array $input as the form sends it, by question ID
	 * @param int $files how many files were uploaded
	 * @param array $errors gets what is wrong
	 * @return array{question: string, answer: string, files?: true}[]
	 */
	public function answers(Entity $form, array $input, int $files, array &$errors): array
	{
		$questions = $this->questions($form);
		$answers = [];
		foreach ($questions AS $question)
		{
			if (!$question->conditional)
			{
				$this->visit($question, '', $questions, $input, $files, $answers, $errors);
			}
		}
		if (!$errors && !array_filter($answers, fn(array $answer) => $answer['answer'] !== '' || $files && isset($answer['files'])))
		{
			$errors[] = \XF::phrase('mcn_craftlink_appeal_nothing_answered');
		}
		return array_values($answers);
	}

	/** @param mixed $parent the answer of the question it follows up, '' for none */
	private function visit(Entity $question, $parent, array $questions, array $input, int $files, array &$answers, array &$errors): void
	{
		$id = $question->questionid;
		if (isset($answers[$id]))
		{
			return;
		}
		$value = $question->type === 'file_upload' ? ($files ? 'files' : '') : $this->value($question, $input);
		if ($this->isAnswered($question))
		{
			foreach ($this->problems($question, $value, $parent) AS $problem)
			{
				$errors[] = $problem;
			}
			$answers[$id] = ['question' => $this->wording($question), 'answer' => $this->text($question, $value)]
				+ ($question->type === 'file_upload' ? ['files' => true] : []);
		}
		if ($value === '')
		{
			return;
		}
		foreach ($questions AS $next)
		{
			if (in_array($next->questionid, $question->hasconditional) && $question->isValidConditionalAnswer($next->conanswer, $value))
			{
				$this->visit($next, $value, $questions, $input, $files, $answers, $errors);
			}
		}
	}

	/** What was given, as Advanced Forms' own checks expect it, or '' when that is nothing or nonsense. */
	private function value(Entity $question, array $input): string|array
	{
		if ($question->isCraftLinkLocked())
		{
			// Whatever was sent: the box can't be typed in.
			return $question->getDefaultAnswer();
		}
		$id = $question->questionid;
		$given = $input[$id] ?? '';
		$choices = $question->type === 'yes_no' ? 2 : count($question->getExpectedAnswers());
		$isChoice = fn($choice) => is_scalar($choice) && ctype_digit((string) $choice) && $choice >= 1 && $choice <= $choices;
		switch ($question->type)
		{
			case 'yes_no':
			case 'radio':
			case 'select':
				return $isChoice($given) ? (string) $given : '';

			case 'checkboxes':
			case 'multi_select':
				$given = array_values(array_unique(array_filter((array) $given, $isChoice)));
				return $given ?: '';

			case 'checkbox':
				return $given ? (string) \XF::phrase('yes') : '';

			case 'datetime_input':
				$date = is_array($given) ? $this->line($given['date'] ?? '') : '';
				return $this->date($date === '' ? '' : trim($date . ' ' . $this->line($given['time'] ?? '')));

			case 'date_input':
			case 'time_input':
				return $this->date($this->line($given));

			case 'wysiwyg':
				$html = $input[$id . '_html'] ?? '';
				return $given === '' && is_string($html) && $html !== '' ? trim(BbCode::renderFromHtml($html)) : $this->line($given);
		}
		return $this->line($given);
	}

	private function line($given): string
	{
		return is_scalar($given) ? trim(str_replace("\r", '', (string) $given)) : '';
	}

	private function date(string $given): string
	{
		return $given !== '' && strtotime($given) !== false ? $given : '';
	}

	/** @param string|array $value */
	private function problems(Entity $question, $value, $parent): array
	{
		if ($value === '')
		{
			// Advanced Forms' own check takes no answer for one that breaks its other rules.
			$needed = $question->type === 'checkboxes' && $question->checkmin && $question->checkerror !== '' ? $question->checkerror : '';
			return array_filter([$question->error !== '' ? $question->error : $needed]);
		}
		$problems = $question->type === 'file_upload' ? [] : $question->getAnswerErrors($value, $parent);
		if (is_string($value) && mb_strlen($value, 'UTF-8') > self::MAX_ANSWER)
		{
			$problems[] = \XF::phrase('please_enter_value_using_x_characters_or_fewer', ['count' => self::MAX_ANSWER]);
		}
		return $problems;
	}

	/** @param string|array $value */
	private function text(Entity $question, $value): string
	{
		if ($value === '' || $question->type === 'file_upload')
		{
			return '';
		}
		$text = (string) $question->getFormattedAnswer($value);
		return $question->type === 'wysiwyg' ? trim($this->app->stringFormatter()->stripBbCode($text)) : $text;
	}

	private function wording(Entity $question): string
	{
		return trim(preg_replace('/\s+/u', ' ', $this->app->stringFormatter()->stripBbCode($question->text)));
	}

	/** A heading isn't, and a checkbox without a label is only text. */
	private function isAnswered(Entity $question): bool
	{
		return $question->type !== 'header_phrase' && !($question->type === 'checkbox' && $question->expected === '');
	}

	/** @return Entity[] */
	private function allQuestions(int $formId): array
	{
		return $this->repository('Snog\Forms:Question')->getQuestionList($formId)->toArray();
	}
}
