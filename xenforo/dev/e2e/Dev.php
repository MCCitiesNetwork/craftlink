<?php

namespace MinecraftCitiesNetwork\craftlink;

/**
 * Helpers the test scripts call through call.php. This file lives outside the add-on folder,
 * so it never ships in the zip.
 */
class Dev
{
	/** An option that holds several values is passed as a JSON object, the way the database stores it. */
	public static function setOption(string $name, string $value): void
	{
		\XF::repository('XF:Option')->updateOption($name, str_starts_with($value, '{') ? json_decode($value, true) : $value);
	}

	/** Creates a valid member with the test password, if missing. */
	public static function makeUser(string $name): void
	{
		if (\XF::em()->findOne('XF:User', ['username' => $name]))
		{
			return;
		}
		$user = \XF::repository('XF:User')->setupBaseUser();
		$user->username = $name;
		$user->email = $name . '@example.test';
		$user->user_group_id = 2;
		$user->user_state = 'valid';
		$user->Auth->setPassword('devforum-local');
		$user->save();
	}

	/** Makes the user and gives them exactly these mcnCraftlink permissions (comma-separated, or none), on top of their groups'. */
	public static function makeModerator(string $name, string $permissions = ''): void
	{
		self::makeUser($name);
		$values = array_fill_keys(['viewPunishments', 'viewPunishmentStaff', 'viewDeportedNotice',
			'liftPunishments', 'changePunishmentReason', 'changePunishmentEnd', 'handleAppeals'], 'unset');
		foreach (array_filter(explode(',', $permissions)) as $permission)
		{
			$values[$permission] = 'allow';
		}
		$updater = \XF::service('XF:UpdatePermissions');
		$updater->setUser(\XF::em()->findOne('XF:User', ['username' => $name]))->setGlobal();
		$updater->updatePermissions(['mcnCraftlink' => $values]);
	}

	public static function deleteUser(string $name): void
	{
		$user = \XF::em()->findOne('XF:User', ['username' => $name]);
		if ($user)
		{
			$user->delete();
		}
	}

	public static function importReport(): void
	{
		echo json_encode(\XF::registry()->get(\MinecraftCitiesNetwork\craftlink\Service\LinkImporter::REPORT_KEY));
	}

	/** Prints the id of the forum group with this title, creating it if missing. */
	public static function makeGroup(string $title): void
	{
		$group = \XF::em()->findOne('XF:UserGroup', ['title' => $title]);
		if (!$group)
		{
			$group = \XF::em()->create('XF:UserGroup');
			$group->title = $title;
			$group->user_title = '';
			$group->save();
		}
		echo $group->user_group_id;
	}

	/** Posts a thread as the user in the first forum and prints its id. */
	public static function makeThread(string $name, string $title): void
	{
		$user = \XF::em()->findOne('XF:User', ['username' => $name]);
		$forum = self::firstForum();
		\XF::asVisitor($user, function () use ($forum, $title)
		{
			$creator = \XF::service('XF:Thread\\Creator', $forum);
			$creator->setContent($title, 'Testing the Minecraft name and head.');
			$creator->setIsAutomated();
			$thread = $creator->save();
			echo $thread->thread_id;
		});
	}

	public static function reply(string $threadId, string $name): void
	{
		$user = \XF::em()->findOne('XF:User', ['username' => $name]);
		\XF::asVisitor($user, function () use ($threadId)
		{
			$replier = \XF::service('XF:Thread\Replier', \XF::em()->find('XF:Thread', (int) $threadId));
			$replier->setMessage('Testing a reply.');
			$replier->setIsAutomated();
			$replier->save();
		});
	}

	public static function deleteThread(string $threadId): void
	{
		$thread = \XF::em()->find('XF:Thread', (int) $threadId);
		if ($thread)
		{
			$thread->delete();
		}
	}

	/** Puts one of CraftLink's widgets in the forum list sidebar, if missing: makeWidget('status'). */
	public static function makeWidget(string $name): void
	{
		if (\XF::em()->findOne('XF:Widget', ['widget_key' => "mcn_craftlink_test_$name"]))
		{
			return;
		}
		$widget = \XF::em()->create('XF:Widget');
		$widget->widget_key = "mcn_craftlink_test_$name";
		$widget->definition_id = "mcn_craftlink_$name";
		$widget->positions = ['forum_list_sidebar' => 5];
		$widget->options = [];
		$widget->save();
	}

	public static function deleteWidget(string $name): void
	{
		$widget = \XF::em()->findOne('XF:Widget', ['widget_key' => "mcn_craftlink_test_$name"]);
		if ($widget)
		{
			$widget->delete();
		}
	}

	/**
	 * Creates an Advanced Forms form that stores its answers, with these questions (a JSON list of
	 * question values), and prints {form, questions} ids. A price makes it a paid form.
	 */
	public static function makeForm(string $title, string $questions, string $price = '0'): void
	{
		$form = \XF::em()->create('Snog\Forms:Form');
		// Advanced Forms insists on a user criterion; everyone, guests included, is outside group 999999.
		$form->user_criteria = [['rule' => 'not_user_groups', 'data' => ['user_group_ids' => [999999]]]];
		$form->bulkSet(['position' => $title, 'active' => true, 'subject' => $title, 'store' => true, 'display' => 1, 'thanks' => 'Thanks',
			'pmsender' => 'admin', 'inthread' => true, 'node_id' => self::firstForum()->node_id]);
		if ($price !== '0')
		{
			$form->bulkSet(['cost_amount' => $price, 'cost_currency' => 'USD', 'payment_profile_ids' => [1]]);
		}
		$form->save();

		$ids = [];
		foreach (json_decode($questions, true) as $i => $values)
		{
			$question = \XF::em()->create('Snog\Forms:Question');
			$question->bulkSet($values + ['posid' => $form->posid, 'type' => 'text', 'text' => 'Question ' . ($i + 1),
				'display' => $i + 1, 'expected' => '', 'questionpos' => 1, 'format' => '{question} {answer}']);
			$question->save();
			$ids[] = $question->questionid;
		}
		echo json_encode(['form' => $form->posid, 'questions' => $ids]);
	}

	/** Deletes the form with what was submitted to it, threads included. */
	public static function deleteForm(string $formId): void
	{
		$form = \XF::em()->find('Snog\Forms:Form', (int) $formId);
		if ($form)
		{
			// Each submission posts a thread titled with the form's subject.
			foreach (\XF::finder('XF:Thread')->where('title', $form->subject)->fetch() as $thread)
			{
				$thread->delete();
			}
			$form->delete();
		}
		\XF::repository('Snog\Forms:Question')->deleteQuestions((int) $formId);
		foreach (['xf_snog_forms_logs', 'xf_snog_forms_submit_purchase'] as $table)
		{
			\XF::db()->delete($table, 'form_id = ?', (int) $formId);
		}
	}

	/** Prints the answers stored with the form's latest unpaid submission. */
	public static function purchaseAnswers(string $formId): void
	{
		$purchase = self::latestPurchase($formId);
		echo json_encode($purchase->extra_data['question']);
	}

	/** Submits the form's latest paid submission as its payment arriving would, with nobody logged in. Prints what the payment log would say. */
	public static function completePurchase(string $formId): void
	{
		\XF::setVisitor(\XF::repository('XF:User')->getGuestUser());
		$purchase = self::latestPurchase($formId);
		$request = \XF::em()->create('XF:PurchaseRequest');
		$request->bulkSet(['request_key' => 'craftlink-test', 'extra_data' => ['purchase_id' => $purchase->purchase_id]]);
		// Setting purchaseRequest on a plain state looks it up by key, and this one isn't saved.
		$state = new class($request) extends \XF\Payment\CallbackState
		{
			public function __construct(\XF\Entity\PurchaseRequest $request)
			{
				$this->purchaseRequest = $request;
			}
		};
		$state->paymentResult = \XF\Payment\CallbackState::PAYMENT_RECEIVED;

		$class = \XF::extendClass('Snog\Forms\Purchasable\FormSubmit');
		(new $class('snog_forms_form_submit'))->completePurchase($state);
		echo $state->logType . ': ' . $state->logMessage;
	}

	private static function latestPurchase(string $formId): \Snog\Forms\Entity\SubmitPurchase
	{
		return \XF::finder('Snog\Forms:SubmitPurchase')->where('form_id', (int) $formId)->order('purchase_id', 'DESC')->fetchOne();
	}

	private static function firstForum(): \XF\Entity\Forum
	{
		return \XF::finder('XF:Forum')->order('node_id')->fetchOne();
	}

	/** Stores a StopForumSpam answer that gets this name rejected when it signs up from this computer, as their site would give. */
	public static function rejectSignup(string $name): void
	{
		$url = 'https://api.stopforumspam.org/api?f=json&unix=1&username=' . urlencode($name) . '&email=' . urlencode($name . '@example.test') . '&ip=127.0.0.1';
		$known = ['appears' => 1, 'frequency' => 255, 'lastseen' => \XF::$time];
		\XF::db()->query('REPLACE INTO xf_registration_spam_cache (cache_key, result, timeout) VALUES (?, ?, ?)', [
			'stopForumSpam_' . sha1($url),
			serialize(['success' => 1, 'username' => $known, 'email' => $known, 'ip' => $known]),
			\XF::$time + 600,
		]);
	}

	/** Prints an OAuth access token for this member, as if they had signed in to the bot with this scope. */
	public static function accessToken(string $username, string $scope): void
	{
		$db = \XF::db();
		$clientId = '9000000000000001';
		$db->query("REPLACE INTO xf_oauth_client (client_id, client_secret, client_type, title, description, redirect_uris, allowed_scopes, active, creation_date)
			VALUES (?, ?, 'confidential', 'CraftLink test client', '', '[]', ?, 1, ?)", [$clientId, bin2hex(random_bytes(16)), json_encode([$scope]), \XF::$time]);
		$token = bin2hex(random_bytes(32));
		$db->insert('xf_oauth_token', ['token' => $token, 'client_id' => $clientId, 'issue_date' => \XF::$time, 'last_use_date' => \XF::$time,
			'user_id' => $db->fetchOne('SELECT user_id FROM xf_user WHERE username = ?', $username), 'expiry_date' => \XF::$time + 600,
			'scopes' => json_encode([$scope => true])]);
		echo $token;
	}

	public static function removeAccessTokens(): void
	{
		$db = \XF::db();
		$db->delete('xf_oauth_token', "client_id = '9000000000000001'");
		$db->delete('xf_oauth_client', "client_id = '9000000000000001'");
	}
}
