# Staff Actions and Appeals Implementation Plan

**Goal:** staff lift and change punishments from the forum, and punished players appeal them there, including banned players who never linked.
**Spec:** `docs/superpowers/specs/2026-12-24-staff-actions-and-appeals-design.md`. Read it with this plan: the plan fixes names, order and tests, and the spec says what each rule is for.
**Release:** 0.3.0, after Deportation 2.3.0.

## How to work through this

- **Two halves at once.** After Tasks 1 and 2, the forum half (3 to 7) and the plugin half (8 to 12) don't touch the same files, so they can be built at the same time. Within a half, go in order. The test forum's database is shared: never run PHPUnit and Playwright together, or edit the add-on's PHP while either runs.
- **Task 13 needs Deportation 2.3.0** on the Maven repository. Nothing else waits for it.
- **Every task is test-first:** write the test, see it fail for the stated reason, implement, run it again, run that half's whole suite, run `zsh scripts/scrub-check.sh`, commit. Each task is one local commit on `staff-actions-appeals`, once the user has approved this plan. Nothing is pushed.
- **Baseline:** 404 plugin tests, 101 PHPUnit tests, 16 Playwright tests. Run them before Task 1 and write down the counts.
- **Commands** are in `CLAUDE.md`. `--tests` and `--filter` succeed when they match nothing, so check the number run.
- **Layout** changes are looked at in 390, 1280, 1600, 1920 and 2560 wide, at full width and dark, before their task is done.

**Conventions:** the playbook skills `threading`, `configuration`, `localisation`, `modules`, `testing` and `release`.

**Names used in both halves**

| Thing | Values |
|---|---|
| Job types | `punishment_action`, `deportation_action` |
| What a server can do (`actions`) | `punishment`, `deportation` |
| Action | `lift`, `change` |
| Answer `code` | `done`, `already_lifted`, `refused` |
| Refusal `reason` | `expired`, `not_found`, `changed_since`, `is_deportation`, `not_deported`, `mute_not_active`, `mute_unknown`, `invalid`, `failed` |
| `warnings` | `mute_not_ended`, `mute_not_updated`, `group_not_removed`, `other` |
| Limits | reason 256 characters, 173 for a deportation; 15 minutes for an action |

All times are Unix seconds. `reason` and `ends_at` appear in `changes` and `expected` only for the fields being changed, and an `ends_at` of null means permanent.

## Review focus

What a person is most likely to run into, and the task that tests it:

1. A lift that worked, whose answer was lost, must not show as failed or credit the wrong person (Tasks 3, 9).
2. A deportation's mute must never be ended while the player may still be deported (Tasks 9, 13).
3. A new member waiting for email confirmation must be able to write in their appeal, on a forum guests can't view (Tasks 5, 7).
4. A deleted member's appeal must not open for guests, whose user ID is also 0 (Task 5).
5. A slow forum must never hold up a login or hide the ban message (Task 12).

---

## Task 1: Open 0.3.0 and extend the contract

**Files:** `plugin/gradle.properties` (`0.3.0-SNAPSHOT`, so that XenForo's version_id is 30070), `contract/v1/README.md`, and these samples in `contract/v1/`:

| Sample | Content |
|---|---|
| `handshake.response.json` | `features`: `["batch", "punishments", "actions", "appeals"]` |
| `jobs-claim.types.request.json` | the plain claim, with `"types": ["linked", "unlinked", "resync", "punishment_action", "deportation_action"]` |
| `jobs-claim.actions.response.json` | the two jobs below |
| `jobs-result.request.json` | `{"code": "done", "reason": null, "warnings": [], "punishment": {"reason": "Griefing at spawn", "ends_at": 1801353600, "lifted": false}}` |
| `jobs-result.refused.request.json` | `{"code": "refused", "reason": "changed_since", "warnings": [], "punishment": {"reason": "Griefing", "ends_at": null, "lifted": false}}` |
| `jobs-result.warning.request.json` | `done`, with `group_not_removed` |
| `jobs-result.gone.request.json` | `refused`, `not_found`, with `punishment` null |
| `jobs-result.response.json` | `{"success": true}` |
| `servers-status.actions.request.json` | the plain report, with `"actions": ["punishment", "deportation"]`. The two plain samples stay as they are, for older plugins. |
| `appeal-codes.request.json` | `{"uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch"}` |
| `appeal-codes.response.json` | `{"url": "https://forum.example.com/appeals/", "code": "KXWT-4H7R", "expires_at": 1798763400}` |
| `appeal-codes.linked.response.json` | the same with `code` and `expires_at` null |
| `appeal-codes.off.response.json` | error `craftlink_appeals_off` |

```json
{"jobs": [
  {"id": 91, "type": "punishment_action", "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch",
   "payload": {"source": "libertybans", "id": 41, "type": "ban", "action": "change",
    "expected": {"reason": "Griefing", "ends_at": null}, "changes": {"reason": "Griefing at spawn", "ends_at": 1801353600},
    "operator": {"name": "Forum Staff", "uuid": null}}},
  {"id": 92, "type": "deportation_action", "uuid": "853c80ef-3c37-49fd-aa49-938b674adae6", "name": "jeb_",
   "payload": {"source": "libertybans", "id": 42, "type": "deportation", "action": "lift", "expected": {}, "changes": {},
    "operator": {"name": "Forum Staff", "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5"}}}],
 "lease_seconds": 60}
```

- [ ] Add the samples. `python3 contract/check.py` fails: they aren't listed in the README.
- [ ] Document the calls with the spec's API rules. `punishment` in a result is null when the punishment is gone. A malformed result gets 400 `craftlink_invalid_result`.
- [ ] The check passes, and so does the plugin suite: the client ignores features it doesn't know.
- [ ] Commit: `Contract: staff actions and appeal codes`

## Task 2: Tables, options, permissions and the upgrade

**Files:** `Setup.php`, `_data/{permissions,options,phrases}.xml`, `dev/phrases.json`, `TestCase.php` and `reset.sh` (clear the new tables), `install.spec.js`, `uninstall_check.sh`

Tables, all prefixed `xf_mcn_craftlink_`. Every row about a punishment has `source` varchar 20, `source_id` bigint, and the copy: `punishment_type`, `minecraft_uuid`, `minecraft_name`, `reason`, `start_date`, `end_date`, typed as in `punishment`.

| Table | Other columns | Keys |
|---|---|---|
| `action` | `action_id`; `job_id`; `appeal_id` default 0; `action` varchar 10; `new_reason` text null; `new_end_date` bigint null; `user_id`, `username`; `state` varchar 12; `refusal` varchar 20; `warnings` varchar 100; `api_key_id`; `create_date`, `expiry_date`, `finish_date` | primary; `job_id`; (`source`, `source_id`, `state`); (`state`, `expiry_date`); `create_date` |
| `appeal` | `appeal_id`; `user_id`, `username`; `state` varchar 10; `outcome` varchar 10; `create_date`; `last_message_date`; `awaiting_staff` tinyint; `decide_date`, `decide_user_id`, `decide_username`; `email` tinyint default 1 | primary; (`source`, `source_id`, `state`); (`state`, `awaiting_staff`, `last_message_date`); `user_id` |
| `appeal_message` | `message_id`, `appeal_id`, `user_id`, `username`, `is_staff`, `message` text, `message_date` | primary; (`appeal_id`, `message_date`) |
| `appeal_code` | `code` char 8, `minecraft_uuid`, `minecraft_name`, `api_key_id`, `expiry_date` | primary `code`; unique `minecraft_uuid` |
| `code_attempt` | `attempt_id`, `ip` varbinary 16, `attempt_date` | primary; (`ip`, `attempt_date`) |

Changed tables: `punishment` gains `lifted_by_user_id` int default 0 and `lifted_by_username` varchar 50 default `''`; `server` gains `actions` varchar 50 default `''`; `link_code` gains `for_appeal` tinyint default 0.

- Action states: `pending`, `done`, `already`, `refused`, `unconfirmed`. `new_end_date` null means "not changed", and 0 means permanent.
- Appeal states: `open`, `accepted`, `denied`. Outcomes: `''`, `lifted`, `changed`.
- Permissions in `mcnCraftlinkModerator`: `liftPunishments`, `changePunishmentReason`, `changePunishmentEnd`, `handleAppeals`. They are only declared. Setup never grants them, and never calls `applyPunishmentPermissions` again, which would undo an admin's choices.
- Options: `mcnCraftlinkAppeals` (onoff, 0), `mcnCraftlinkAppealCooldown` (spinbox, 0 to 365, 14, days).
- `upgrade30070Step1` and `installStep1` share `createActionTables()`, `createAppealTables()` and `alterForActions()`. Uninstalling drops the tables and calls `uninstallContentTypeData(['mcn_craftlink_action', 'mcn_craftlink_appeal'])`.

- The content types and the listener are registered in Tasks 4 and 5, with the classes they name.

- [ ] `install.spec.js`: 14 tables exist; the new columns exist; nobody has any of the four permissions; both options have their defaults. It fails: the tables are missing.
- [ ] Implement, build, and run `xf-addon:upgrade` with `--force` from 0.2.0. Don't uninstall first.
- [ ] `install`, the data check and PHPUnit pass. The four permissions show for a group and when appointing a moderator.
- [ ] Commit: `Add-on: tables, options and permissions for actions and appeals`

---

# The forum half

## Task 3: Actions through the job queue

**Files:** create `Entity/Action.php`, `Repository/ActionRepository.php`, `tests/Feature/Api/ActionResultTest.php`, `tests/Feature/ActionRequestTest.php`; modify `JobRepository`, `ServerRepository`, `PunishmentRepository`, `Entity/Punishment.php`, `Api/Controller/{Jobs,Servers,CraftLink}.php`, `Cron/CleanUp.php`

```php
class ActionRepository extends Repository {
	public const LIFETIME = 900;
	/** @param array{reason?: string, end_date?: int} $changes empty to lift. @throws PrintableException */
	public function request(User $by, Punishment $punishment, string $action, array $changes, int $appealId = 0): Action;
	/** Why this can't be asked for, as a phrase name, or null. */
	public function problem(User $by, Punishment $punishment, string $action, array $changes): ?string;
	/** Stores a server's answer. False when the server doesn't hold the job, or it was already answered. */
	public function finish(int $jobId, int $apiKeyId, array $result): bool;
	/** Marks those past their time unconfirmed, and stops handing them out. */
	public function expire(): void;
}
JobRepository::claim(int $apiKeyId, int $limit, int $leaseSeconds, array $types): array
ServerRepository::canAct(string $what): bool // a report in the last 60 seconds that lists it
Punishment::getPendingAction(): ?Action
```

- `request()` locks the punishment's row, checks `problem()`, and saves the action and its job in one transaction.
- `claim()` calls `expire()` first, gives only the asked types, and puts action types first. A claim without `types` gets `linked`, `unlinked` and `resync`. Expiring sets the job's `failed` to 1 without an error log line, so that it isn't handed out but a late answer still finds it.
- `finish()` handles the action, the punishment's row and the job in one transaction. Leave `report_date` alone.

| Answer | Action | Punishment row |
|---|---|---|
| `done`, lift | `done` | lifted now, by this forum account, and by its linked Minecraft account if it has one |
| `done`, change | `done` | `reason` and `end_date` from the answer |
| `already_lifted` | `already` | lifted, nobody credited, date left unknown |
| `refused` | `refused` | unchanged |

- An empty `expected` or `changes` must go out as `{}`, not `[]`. PHPUnit can't tell them apart, so `api_http.spec.js` checks the raw text.
- Entities hold `source_id` and end dates with `'max' => PHP_INT_MAX`. XenForo's default stops at 2106. A test changes the end of a ban to 100 years from now.
- `mergeCurrent()` and `mergeOld()` keep a deportation's whole reason when the report has only its shortened form: the first 172 or 171 UTF-16 units and `…`. Test it with a 200-character reason, and with a really changed one.
- A change that leaves the reason alone neither sends it nor checks its length, in Change and in accepting an appeal. Test it with a 200-character deportation reason.
- `mergeCurrent()` also clears `lifted_by_user_id` and `lifted_by_username` when it opens a punishment again.

- [ ] `ActionRequestTest`:
  - `test_without_the_permission_nothing_can_be_asked`, for each of the three permissions
  - `test_nobody_acts_on_their_own_punishment`, by the linked account, with every permission
  - `test_only_one_action_can_be_pending`
  - `test_nothing_is_queued_when_no_server_can_do_it`: none reporting, one 61 seconds old, one that lists only `punishment` when a deportation is asked for
  - `test_a_kick_an_expired_and_a_lifted_punishment_are_refused`
  - `test_bad_reasons_are_refused`: blank, 257 characters, 174 for a deportation, a line break, `%VICTIM%`, and `Deportation: x` on a mute. 256 emoji are accepted.
  - `test_an_end_in_the_past_is_refused`
  - `test_the_payload_matches_the_contract_sample`
- [ ] `ActionResultTest`:
  - `test_an_old_plugin_never_gets_an_action`: a claim without `types` returns only the link job behind it
  - `test_actions_come_before_a_long_queue`: 60 resyncs, then an action; the first claim holds the action
  - `test_a_lift_credits_the_forum_account`
  - `test_a_slightly_older_report_does_not_reopen_it`: the lease holder reports it active 60 seconds later
  - `test_a_repeat_after_a_lost_answer_credits_nobody`: `already_lifted`
  - `test_a_change_stores_what_the_server_returned`
  - `test_a_late_answer_still_counts`: 20 minutes later, after `unconfirmed`
  - `test_an_answer_counts_once` and `test_another_server_cannot_answer`: 404 `craftlink_job_not_held`
  - `test_a_reopened_punishment_forgets_the_forum_account`
  - `test_a_status_without_actions_clears_them`
- [ ] Implement, add the calls to `api_http.spec.js`, and run everything.
- [ ] Commit: `Add-on: staff actions through the job queue`

## Task 4: Lift, Change and the Log tab

**Files:** `Pub/Controller/Punishments.php` (`actionLift`, `actionChange`, `actionLog`), `_data/routes.xml` (`punishments/:int<punishment_id>/`), `Alert/Action.php`, `XF/Entity/User.php`, templates `mcn_craftlink_punishment_{macros,lift,change,log}.html`, `alert_mcn_craftlink_action_{refused,unconfirmed,warning}.html`, `mcn_craftlink.less`, new `dev/e2e/actions.spec.js`, `Dev.php`

- `Punishment` gains `canLift()`, `canChangeReason()`, `canChangeEnd()` and `getLifterName()`. The last prefers the forum account, and links to it.
- The `list` macro gains `arg-canAct` (default false). The portal, player page and other members' profile tab pass true. The buttons sit beside the state; `Pending` replaces them.
- Both forms are overlays with `data-cache="false"`, and reload the page they were opened from, the profile tab included. Load `xf/form.js` where the list shows.
- `Change` shows **Reason** and **Ends** (Permanent, or a date and time in the staff member's time zone), each only with its permission. It sends the values the form was opened with as `expected`.
- **Log** needs `viewPunishmentStaff`. 25 per page.
- `expire()` and a refused `finish()` send the alert.
- `Dev.php` gains `answerAction(code, …)`, which claims and answers as a game server.

- [ ] `actions.spec.js`: a moderator lifts a ban, sees **Pending**, and after the answer **Lifted by** their forum name; changes a reason only, then the end only, then both; a refusal brings an alert with its reason and the buttons back; someone with one permission sees one button or field; no server gives the message at once; the log shows old and new values; the buttons work from the profile tab and return to it; a guest and an ordinary member see none.
- [ ] Implement, including a phone layout for lists of one player, where the buttons go under the text.
- [ ] Look at every width, and dark.
- [ ] Commit: `Add-on: lift and change punishments from the forum`

## Task 5: Appeals, for the player

**Files:** create `Entity/{Appeal,AppealMessage}.php`, `Repository/AppealRepository.php`, `Service/Appeals.php`, `Pub/Controller/Appeals.php`, `Alert/Appeal.php`, `EmailStop/Appeal.php`, `Listener.php`, templates `mcn_craftlink_appeal{s,_view,_create}.html`, `tests/Feature/AppealTest.php`, `dev/e2e/appeals.spec.js`; modify the `list` macro, `routes.xml` (`appeals/`, `appeals/:int<appeal_id>/`)

```php
class Appeals extends AbstractService {
	/** @throws PrintableException */
	public function open(User $user, Punishment $punishment, string $message): Appeal;
	public function reply(Appeal $appeal, User $by, string $message): AppealMessage;
}
AppealRepository::nextDate(string $source, int $sourceId): int // when it can be appealed again; 0: now
AppealRepository::openFor(string $source, int $sourceId): ?Appeal
Appeal::canView(): bool; canReply(): bool; canHandle(): bool; isEnded(): bool; authorName(AppealMessage $message)
```

- **Who may open one:** the visitor's linked Minecraft account is the punished one, or they hold a ban-screen code for it (Task 7). Appeals are on, the punishment is active and not a kick, none is open, and `nextDate()` has passed. Never check XenForo permissions here.
- **`nextDate()`** is the latest `decide_date` of a decided appeal of this punishment, by anyone, plus the option's days. Reopening clears `decide_date`.
- **`canView()`** needs a visitor who is logged in, and is either its owner or has `handleAppeals`. A `user_id` of 0 never matches.
- **`isEnded()`** is true for an open appeal whose punishment is gone, lifted or expired. Nobody can reply to it.
- `Pub/Controller/Appeals` overrides `assertViewingPermissions`, and requires login except on its front page.
- Messages: 1 to 2,000 characters, plain text, shown with `structured_text()`, `assertNotFlooding('mcn_craftlink_appeal', 30)`. Staff show as **Staff** without `viewPunishmentStaff`, in the page, alerts and emails.
- `Listener::userContentChangeInit` covers merging, renaming and deleting for `appeal`, `appeal_message` and `action`.
- The player's button place shows **Appeal**, **View appeal**, or **Appeal again from** and the date.

- [ ] `AppealTest`:
  - `test_a_member_waiting_for_email_confirmation_can_appeal_and_reply`
  - `test_it_works_on_a_forum_guests_cannot_view`
  - `test_a_second_appeal_waits_for_the_cooldown`: day 13 refused, day 14 accepted; accepted at once with 0 days
  - `test_the_cooldown_follows_the_punishment_to_another_forum_account`
  - `test_an_adjusted_punishment_can_be_appealed_again_after_the_cooldown`
  - `test_only_one_can_be_open`
  - `test_a_deleted_members_appeal_is_closed_to_guests`
  - `test_the_new_owner_of_the_minecraft_account_cannot_read_it`
  - `test_merging_members_moves_their_appeals`
  - `test_an_appeal_ends_with_its_punishment`, and is open again when the punishment is reopened
  - `test_nothing_can_be_opened_while_appeals_are_off`, and old ones stay readable
- [ ] `appeals.spec.js`: a member appeals from the profile tab and from **Appeals**, writes, and sees "Staff"; text with HTML and BB code shows as typed.
- [ ] Implement, look at every width, and dark.
- [ ] Commit: `Add-on: players can appeal a punishment`

## Task 5b: The appeal form

**Files:** `Option/AppealForm.php`, `Service/AppealForm.php`, `Attachment/AppealMessage.php`, `Setup.php`, `Entity/AppealMessage.php`, `Service/Appeals.php`, `Pub/Controller/Appeals.php`, the create and view templates, `_data` options and content type fields. Tests: `AppealFormTest`, `appeals.spec.js`.

**Interfaces:** `AppealForm::current(): ?Form` (null means the text field), `AppealForm::answers(Form $form, array $input, string $hash, array &$errors): array` (a list of `question` and `answer`), `Appeals::open(User $user, Punishment $punishment, string $message, array $answers = [], string $hash = '')`. `appeal_message` gets `answers` (JSON) and `attach_count`.

- [ ] Write the failing PHPUnit tests listed in the spec under "PHPUnit, the form"
- [ ] Run them and see them fail for the missing service
- [ ] Add the columns, option, service and attachment handler; no class may name an Advanced Forms class unless the add-on is on
- [ ] Show the form with Advanced Forms' `question` macro, and the answers above the conversation
- [ ] Browser test: a form with choices, a follow-up question, a required answer and a file; then the same with no form picked
- [ ] Look at it at every width in CLAUDE.md, and in dark mode
- [ ] Run everything, then commit

## Task 6: Appeals, for staff

**Files:** `Pub/Controller/Appeals.php` (`actionManage`, `actionAccept`, `actionDeny`, `actionReopen`), `Service/Appeals.php`, `ActionRepository`, `XF/Entity/User.php` (`getCraftLinkAppealCount()`), templates `mcn_craftlink_appeal_{manage,accept,deny}.html`, email templates `mcn_craftlink_appeal_{reply,decided}`, `_data/template_modifications.xml` (staff bar), tests as in Task 5

```php
Appeals::accept(Appeal $appeal, User $by, string $action, array $changes, string $message): Action; // 'lift' or 'change'
Appeals::deny(Appeal $appeal, User $by, string $message): void;
Appeals::reopen(Appeal $appeal, User $by): void;
/** Called by ActionRepository::finish() in its transaction. */
Appeals::actionFinished(Action $action): void;
```

- **Accept** opens a box with **Lift it** and **Reduce or change it** as two choices. The second holds the same fields as Task 4, filled in with the values now. Each choice and field needs its own permission, and Accept is hidden without any. A change that changes nothing is refused.
- `accept()` only queues the action, with the appeal's ID. The optional message is posted at once.
- `actionFinished()`: `done` or `already` makes the appeal `accepted`, with outcome `lifted` or `changed`, decided by the staff member who asked. `refused` and `unconfirmed` leave it open.
- The player is told only then: "lifted", or the new end or reason. Alert always; email if their account is confirmed and not banned, and `email` is 1. The stop link sets it to 0.
- **Reopen** needs a denied appeal, an active punishment and no newer open appeal.
- **Appeals** is a tab beside the types for those with `handleAppeals`, who may not have the portal's permission. Its own tabs are Open, Accepted and Denied. Waiting for staff first, then oldest. Ended ones aren't counted or listed as open.
- The appeal page links earlier appeals of the same punishment, for staff only.
- A staff member who has replied gets an alert when the player answers.

- [ ] `AppealTest` gains:
  - `test_accepting_by_lifting_waits_for_the_server`: open and pending, then accepted
  - `test_accepting_by_changing_keeps_the_punishment_active`: outcome `changed`, the new end stored, the player told of it
  - `test_a_refused_action_leaves_the_appeal_open`, and the same for `unconfirmed`
  - `test_accepting_needs_the_permission_for_each_part`: lift only, reason only, end only, none
  - `test_accepting_with_nothing_changed_is_refused`
  - `test_nobody_decides_their_own_appeal`
  - `test_reopening_clears_the_cooldown`, and is refused when a newer one is open
  - `test_the_count_leaves_out_ended_and_answered_appeals`
  - `test_an_unconfirmed_address_gets_no_email`
- [ ] `appeals.spec.js` gains: accept by lifting, accept by shortening, deny and reopen; the staff count; earlier appeals.
- [ ] Implement, look at every width, and dark. Check that `dev/check.php` compiles the email templates.
- [ ] Commit: `Add-on: staff answer, accept, adjust and deny appeals`

## Task 7: The code from the ban screen

**Files:** create `Api/Controller/AppealCodes.php`, `Repository/AppealCodeRepository.php`, `tests/Feature/Api/AppealCodesTest.php`, `tests/Feature/AppealCodeEntryTest.php`; modify `Pub/Controller/{Appeals,Link}.php`, `Entity/LinkCode.php`, `XF/Pub/Controller/RegisterController.php`, `Service/Linker.php`, link templates, `Cron/CleanUp.php`, `register.spec.js`, `link_page.spec.js`

```php
class AppealCodeRepository extends Repository {
	public const ALPHABET = 'BCDFGHJKMNPQRTVWXY3479';
	public const LIFETIME = 1800;
	/** The player's live code, with a fresh half hour, or a new one. */
	public function issue(string $uuid, string $name, int $apiKeyId): string;
	/** Swaps a typed code for a link code that lasts an hour, and uses it up. Null when it is wrong. @throws PrintableException over the limit */
	public function exchange(string $typed, string $ip): ?LinkCode;
}
```

- `exchange()` counts wrong codes: 8 in 5 minutes or 16 in 30, for an address, with an IPv6 cut to its /64. A right code isn't counted, and isn't accepted while over the limit. Never write to `xf_login_attempt`.
- The link code it makes has `for_appeal` 1. After confirming, logging in or signing up with one, the player goes to `appeals/`.
- **A member linked to another Minecraft account** who opens such a link sees that account's active punishments with **Appeal**, without linking. Opening the appeal uses the code up.
- An empty **Appeals** page after a ban-screen code says to try again in a minute.
- The three faults: `Link` overrides `assertViewingPermissions`; a code that goes bad in sign-up stays refused until the visitor chooses to go on without it; an account in the `rejected` state isn't linked.

- [ ] `AppealCodesTest`: a new code matches `^[B-DF-HJKMNP-RTVWXY3479]{4}-[…]{4}$`; asking again gives the same code with a later expiry; a linked player gets no code; off gives 403 `craftlink_appeals_off`; an invalid UUID gives 400.
- [ ] `AppealCodeEntryTest`: lower case, spaces and no hyphen work; it works once; the ninth wrong code in 5 minutes is refused, and a right one then too; two addresses in one /64 share the count; a wrong code doesn't touch login attempts; `craftlink/link/<short code>/` is refused; a guest on a private forum can enter one.
- [ ] `register.spec.js` and `link_page.spec.js`: from the code through sign-up to the ban and its button, with **New members must sign up from /link** both on and off; the same by logging in; the member linked to another account; each of the three faults.
- [ ] Implement, look at every width, and dark.
- [ ] Commit: `Add-on: appeal with a code from the ban screen`

---

# The plugin half

## Task 8: The forum client

**Files:** `core/forum/{ForumApi,HttpForumApi,ForumJson,ServerStatus,Handshake}.java`, `core/status/StatusReporter.java`, `core/poll/Poller.java`; new in `core/punishment`: the records below; new `core/forum/AppealCode.java`; tests `HttpForumApiTest`, `ForumJsonTest`, `StatusReporterTest`, `FakeForumApi`

```java
record End(@Nullable Instant at) {}                                    // null: permanent
record Edit(@Nullable String reason, @Nullable End end) {}             // null: not changed
record ActionRequest(long id, PunishmentType type, UUID player, Kind kind, Edit expected, Edit changes,
                     String operatorName, @Nullable UUID operator) {}  // Kind: LIFT, CHANGE
record ActionAnswer(Code code, @Nullable Refusal refusal, Set<Warning> warnings, @Nullable PunishmentRecord now) {}
record AppealCode(String url, @Nullable String code) {}

ClaimedJobs claimJobs(int limit, Set<String> types);
void answer(long jobId, ActionAnswer answer);      // succeeds too when another server holds the job
/** Empty when the forum has appeals turned off, or is too old. */
Optional<AppealCode> requestAppealCode(UUID player, String name, Duration limit);
record ServerStatus(int playersOnline, int playersMax, Set<String> actions) {}
```

- `Poller` takes a `Supplier<Set<String>>` of the action types this server can do, read for every claim, and adds the three old ones. On a forum without `actions` it offers none.

- [ ] Tests: each contract sample reads and writes as written; an `ends_at` of null differs from a missing one; an unreadable payload fails that job and not the whole claim; a changed set of actions is reported without waiting for the heartbeat; the code request ends at its limit.
- [ ] Implement. Commit: `Plugin: forum client for actions and appeal codes`

## Task 9: Carrying out an action

**Files:** new `core/punishment/{ActionHandler,PunishmentActor,DeportationActor}.java`; modify `PunishmentRegistry`, `JobOutcome`, `JobDispatcher`; tests `ActionHandlerTest`, `JobDispatcherTest`, fakes for both actors

```java
/** What a module can do to the source. An answer that doesn't come in 5 seconds throws PunishmentSource.Unavailable. */
interface PunishmentActor {
    Optional<PunishmentRecord> active(long id, PunishmentType type);
    boolean lift(long id, PunishmentType type);
    Optional<PunishmentRecord> change(long id, Edit changes);
}
interface DeportationActor {
    DeportationAnswer act(ActionRequest request);   // at most 15 seconds
    boolean deported(UUID player);
}
record DeportationAnswer(Outcome outcome, Set<Warning> warnings) {}
// Outcome: DONE, NOT_DEPORTED, OTHER_DEPORTATION, MUTE_UNKNOWN, MUTE_NOT_ACTIVE, RELEASE_PASSED, FAILED, NO_ANSWER

final class ActionHandler implements BatchJobHandler
registry.punishmentActor(…); registry.deportationActor(…); Set<String> registry.actions();
record JobOutcome.Answered(ActionAnswer answer)
```

- `actions()` has `punishment` with a punishment actor, and `deportation` with both.
- The handler follows the spec's "On the game server". One job that meets `Unavailable` is `LEFT`, and the rest carry on.
- `JobDispatcher` keeps owed answers whole, as `Map<Long, ActionAnswer>`, and sends them again before claiming. An action claimed again while its answer is owed isn't run again.

| Deportation's answer | Lift | Change |
|---|---|---|
| `DONE` | check the mute, lift it if active; `done` | `done`, with warnings |
| `NOT_DEPORTED`, `OTHER_DEPORTATION` | check the mute: lifted now is `done`, already gone is `already_lifted` | `refused`, `not_deported` |
| `MUTE_UNKNOWN` | never touch the mute; `refused`, `mute_unknown` | the same |
| `MUTE_NOT_ACTIVE` | | `refused`, `mute_not_active` |
| `RELEASE_PASSED` | | `refused`, `invalid` |
| `FAILED` | never touch the mute. Not deported and no active mute: `already_lifted`. Else `refused`, `failed` | `refused`, `failed`, unless the new values are there |
| `NO_ANSWER` | `LEFT` | `LEFT` |

- [ ] `ActionHandlerTest`, one test for each row of that table for a lift and a change, and:
  - `aLiftedBanIsAnsweredDone`, `anInactiveOneIsAlreadyLifted`, `anExpiredOneIsRefused`, `anExpungedOneIsNotFound`
  - `aLiftedPunishmentIsNeverChanged`: `change` isn't called
  - `aChangeAgainstOtherValuesIsRefused`, comparing only the changed fields
  - `aChangeAlreadyMadeIsDone`, without calling the source; a deportation is still sent on
  - `aShortenedReasonCountsAsTheWholeOne`: a deportation's 200-character reason against its first 172 characters and `…`
  - `aTimeoutIsSettledByReadingAgain`, and is `LEFT` when that fails too
  - `aMuteThatIsADeportationIsRefused`: by wording without a labeller, and by the labeller
  - `badInputIsRefusedNotRetried`: 257 characters, a past end
  - `afterFailedTheMuteIsLeftAlone`, `withoutAnAnswerTheMuteIsLeftAlone`
  - `oneSlowActionDoesNotHoldUpTheNext`
- [ ] `JobDispatcherTest`: `anAnswerThatDidNotLandIsSentAgainWhole`, `anOwedActionIsNotRunAgain`, `linkJobsRunWhenAnActionIsLeft`.
- [ ] Implement. Commit: `Plugin: carry out staff actions`

## Task 10: LibertyBans lifts and changes

**Files:** new `modules/libertybans/…/LibertyBansActor.java`, `LibertyBansActorTest`; modify `LibertyBansBinding`, `FakeLibertyBans`

- Lift with `revokeByIdAndType(id, type)`, never `revokeById`, which fails for an inactive ID. Change with `modifyPunishment`, setting only the given fields with `setReason` and `setEndDate`, never `extendEndDate`.
- Enforcement is global, and broadcasting is none.
- After a change that was saved but whose follow-up failed, or a lift found already done on a repeat, call `unenforcePunishment` or `enforcePunishment` once, so that this server's own copy is right.
- `RejectedExecutionException` means LibertyBans is restarting: `Unavailable`.

- [ ] Tests: the right calls with the right options; only the named field set; permanent and back; a slow answer throws after the limit; a restart throws.
- [ ] Implement. Commit: `LibertyBans module: lift and change punishments`

## Task 11: The setting, and wiring it up

**Files:** `config.yml`, `CraftLinkSettings`, `CraftLinkPlugin`, `messages.yml`, `MessageKeys`, `StatusReplies`, and their tests

- `refuse-forum-actions: false`, with a comment that says it must be set on every server to block them completely. A missing key is false.
- The supplier for `Poller` and `StatusReporter` is empty while it is true, and is read from the live settings. An action claimed just before the setting changed is `LEFT`.
- `/craftlink status` gains one line: forum actions on, refused here, or not available because no module offers them.
- `onDisable` keeps its order. An action waiting on another plugin ends when the CraftLink thread is interrupted.

- [ ] Tests: the default, a missing key, a reload both ways, each status line, `MessageKeysTest`.
- [ ] Implement. Commit: `Plugin: a server can refuse forum actions`

## Task 12: The ban screen

**Files:** new `core/appeal/AppealCodes.java`, `modules/libertybans/…/{BanScreenListener,OwnBan}.java`; modify `CraftLinkPlugin` (`appeals()`), `LibertyBansModule`, `messages.yml`; tests `AppealCodesTest`, `BanScreenListenerTest`, `OwnBanTest`

```java
public final class AppealCodes {
    /** Empty when there is nothing to add. Never throws, and never takes longer than the limit. */
    public Optional<AppealCode> forBanned(UUID player, String name, Supplier<Boolean> ownBan, Duration limit);
}
```

- **Order inside the 3 seconds:** forum connected and offering appeals; not remembered; a free place out of four, or give up at once; the player's own ban; the forum. Remember any answer for 30 seconds, and "off" for 5 minutes for everyone.
- `OwnBan` reads all applicable bans, with `selectionByApplicabilityBuilder(uuid, address)`, type `BAN` and `scopesApplicableToCurrentServer()`, and looks for one whose victim is this player. Not the first only, because a longer ban on their address can come first.
- `BanScreenListener` is on `AsyncPlayerPreLoginEvent` at `HIGHEST`, only for `KICK_BANNED`, and only registered in online mode. It splits into `handle(UUID, String, InetAddress, Component)`, which returns the new text, so no test needs an event. Any failure returns the text unchanged.
- Messages `appeal-screen.code` (`<url>`, `<code>`) and `appeal-screen.linked` (`<url>`). LibertyBans' text comes first, in an empty parent, so its colours don't spread.

- [ ] `AppealCodesTest`: remembered for 30 seconds; the fifth at once gets nothing, without waiting; a slow lookup and a slow forum share one limit; off is remembered for 5 minutes; a forum known to be down isn't asked; an exception gives nothing.
- [ ] `OwnBanTest`: own ban; address only; a sibling's ban on player and address; an own ban behind a longer one on the address.
- [ ] `BanScreenListenerTest`: with a code, linked, nothing to add, and an error.
- [ ] Implement. Commit: `LibertyBans module: an appeal code on the ban screen`

## Task 13: Deportation

**Needs** Deportation 2.3.0 published. Check its final API against the spec first. If it differs, update the spec.

**Files:** `libs.versions.toml` (`deportation = "2.3.0"`), new `modules/deportation/…/DeportationActionsActor.java` and its test; modify `DeportationModule`, `DeportationBinding`

- Every `DeportationActions` type stays in the new class. `DeportationModule` connects it on its own, after the labels, in its own `catch (LinkageError)`. With 2.2.2, or with the service missing, it logs one line, and labels carry on.
- Complete on CraftLink's own executor, never on the main thread. Unknown outcomes are `FAILED`, and unknown warnings `OTHER`.
- `DeportationApi` shows the result once a future completes with `DONE`, with the end cut to milliseconds. Compare ends in whole seconds.
- Use `DeportationActions.MAX_REASON_LENGTH`, and a test that it equals the forum's 173.

- [ ] Tests: each outcome and warning is mapped; a change of the reason keeps the release, and the reverse; permanent; no answer in 15 seconds; an interrupted wait; a missing class or service leaves the labeller registered.
- [ ] Implement. Commit: `Deportation module: lift and change deportations`

---

## Task 14: Documentation, CI and the whole thing together

- [ ] `README.md`: staff actions, appeals, the permissions, the options, and the owner's steps from the spec. `CLAUDE.md`: new tests and commands. The contract README is already done.
- [ ] CI: run the new specs, and the uninstall check with the new tables and alerts.
- [ ] A review by someone who hasn't seen the code, of each half and of the security rules: who may act, who may read an appeal, and the codes. Fix what it finds, test-first.
- [ ] All suites pass, and the counts are above the baseline. Upgrade from 0.2.0, clean install from the zip, uninstall.
- [ ] **By hand, two live servers** on one LibertyBans and one Deportation database:
  - lift and change every type from the forum, with the player online on the other server; time how long a lifted mute takes there
  - accept an appeal by lifting and by shortening
  - two staff at once; an in-game `/unban` just before a forum lift; a server stopped mid-action
  - `refuse-forum-actions` on one server, then both
  - Deportation 2.2.2 on one server and 2.3.0 on the other
  - the ban screen in a real Java client, at a large text size, and on Bedrock through Floodgate, by the user; a bot covers the text itself
  - a banned player joining while the forum is stopped, and while it is slow
  - from the ban screen, through sign-up, to an accepted appeal and joining again
- [ ] Report to the user what passed and what wasn't tested. Pushing and releasing need their go-ahead.
- [ ] Commit: `Docs and CI for staff actions and appeals`
