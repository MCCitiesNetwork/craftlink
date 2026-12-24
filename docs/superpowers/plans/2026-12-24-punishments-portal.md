# Punishments Portal Implementation Plan

**Goal:** the forum shows LibertyBans punishments and deportations in a searchable portal, on profiles, and as a Deported notice beside posts.
**Spec:** `docs/superpowers/specs/2026-12-23-punishments-portal-design.md`. Read it with this plan: the plan fixes names, order and tests, and the spec says what each rule is for.

## How to work through this

- **Order.** Tasks 1 to 7 are the contract and the forum half, 8 to 13 the plugin half, 14 the release checks. Each half can be tested without the other.
- **Every task is test-first:** write the test, run it and see it fail for the stated reason, implement, run it again, run the whole suite of that half, run `zsh scripts/scrub-check.sh`, then commit.
- **Commits** need the user's go-ahead (`CLAUDE.md`). With it, each task is one commit on the branch `punishments-portal`. Without it, leave the work uncommitted.
- **`DF`** is the `xenforo-dev` folder. Commands start in the repo root. Start the forum with `$DF/start.sh`.
- **Baseline.** Before Task 1, run both suites and write down the counts. The source has 224 `@Test` methods today.

| Short name | Command |
|---|---|
| Plugin suite | `cd plugin && ./gradlew build` |
| Forum refresh | `python3 xenforo/build.py && cd $DF/www && php cmd.php xf-addon:rebuild MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs` |
| Data check | `php xenforo/dev/data_check.php $DF/www`, after a refresh |
| PHPUnit | `cd xenforo/php-tests && vendor/bin/phpunit` |
| Playwright | `cd xenforo/dev/e2e && DF=$DF npx playwright test` |

`--tests` and `--filter` succeed when they match nothing, so check the number of tests run.

**Conventions:** the playbook skills `modules`, `threading`, `localisation`, `testing` and `release`. One rule is set aside, as the spec explains: modules stop after the sync threads, not first.

**Names used in both halves:** source `libertybans`; label `deportation`; feature `punishments`; types `ban`, `mute`, `warn`, `kick`, `deportation`. All times are Unix seconds.

---

## Task 1: Open 0.2.0 and extend the contract

The version comes first: at 0.1.6, XenForo's version_id is 10670 and an upgrade step for 0.2.0 would never run.

**Files:**
- Modify: `plugin/gradle.properties` (`version=0.2.0-SNAPSHOT`), `contract/v1/README.md`, `contract/v1/handshake.response.json`
- Create in `contract/v1/`: the samples below

| Sample | Content |
|---|---|
| `handshake.response.json` | `features` becomes `["batch", "punishments"]` |
| `punishments-lease.request.json` | `{"source": "libertybans", "instance_id": "5b4c7f0e-2d2a-4f8e-9a51-3c1e7b2f6d90", "labels": ["deportation"]}` |
| `punishments-lease.response.json` | `{"granted": true, "lease_seconds": 90, "cursor": {"started_at": 1798761600, "id": 41}, "full_read": false}` |
| `punishments-lease.first.response.json` | `{"granted": true, "lease_seconds": 90, "cursor": null, "full_read": true}` |
| `punishments-lease.refused.response.json` | `{"granted": false, "lease_seconds": 90, "cursor": null, "full_read": false}` |
| `punishments-open.response.json` | `{"punishments": [{"id": 41, "type": "ban", "reason": "Griefing", "ends_at": null}, {"id": 42, "type": "deportation", "reason": "Alt account", "ends_at": 1801353600}], "more": false}` |
| `punishments-batch.request.json` | the request below |
| `punishments-batch.response.json` | `{"results": [{"id": 42, "code": null}, {"id": 43, "code": "craftlink_invalid_punishment"}]}` |
| `punishments-batch.lease-not-held.response.json` | `{"errors": [{"code": "craftlink_lease_not_held", "message": "Another game server is syncing punishments.", "params": []}]}` |

```json
{"source": "libertybans", "instance_id": "5b4c7f0e-2d2a-4f8e-9a51-3c1e7b2f6d90",
 "punishments": [
  {"id": 42, "type": "deportation", "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch",
   "reason": "Alt account", "staff_uuid": "853c80ef-3c37-49fd-aa49-938b674adae6", "staff_name": "jeb_",
   "started_at": 1798761600, "ends_at": 1801353600, "lifted": false, "lifted_at": null,
   "lifted_by_uuid": null, "lifted_by_name": null},
  {"id": 43, "type": "ban", "uuid": "853c80ef-3c37-49fd-aa49-938b674adae6", "name": null,
   "reason": "", "staff_uuid": null, "staff_name": "Console", "started_at": 1798761600, "ends_at": null,
   "lifted": true, "lifted_at": 1798765200, "lifted_by_uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5",
   "lifted_by_name": "Notch"}],
 "removed": [17], "cursor": {"started_at": 1798761600, "id": 43}, "history_end": true}
```

- [ ] Add the samples only. Run `python3 contract/check.py`. Expect FAIL: `punishments-….json is not listed in the README`.
- [ ] Document the three endpoints in the README, with the rules from the spec's API section, the 1 to 50 limits, and: a malformed lease, open or batch request gets 400 `craftlink_invalid_batch`; a console has a null UUID and the name `Console`, in `staff_*` and in `lifted_by_*`; dates are whole numbers of 1 or more, and their order isn't checked. Describe the `punishments` feature under `GET handshake`.
- [ ] Run it again. Expect PASS, no output.
- [ ] Run the plugin suite. Expect PASS: the client ignores features it doesn't know.
- [ ] Commit: `Contract: punishments lease, open list and batch`

---

## Task 2: Tables, permissions and the upgrade step

**Files:**
- Modify: `xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink/Setup.php`, `_data/permissions.xml`, `_data/permission_interface_groups.xml`, `xenforo/dev/phrases.json`
- Modify tests: `xenforo/dev/e2e/install.spec.js`, `xenforo/dev/e2e/reset.sh`, `xenforo/php-tests/tests/TestCase.php` (add `punishment` and `punishment_sync` to the cleared tables)

**Interfaces, used by later tasks:**
- Tables `xf_mcn_craftlink_punishment` and `xf_mcn_craftlink_punishment_sync`, with the spec's columns and keys
- Permissions `mcnCraftlink.viewPunishments`, `mcnCraftlink.viewPunishmentStaff`, `mcnCraftlink.viewDeportedNotice`

| Column | Type |
|---|---|
| `punishment_id` | int, auto-increment |
| `source` | varchar 20 |
| `source_id`, `cursor_id` | bigint, unsigned |
| `punishment_type` | varchar 11 |
| `minecraft_uuid`, `staff_uuid`, `lifted_by_uuid`, `instance_id` | varchar 36, default `''` |
| `minecraft_name`, `staff_name`, `lifted_by_name` | varchar 17, default `''` |
| `reason` | text |
| `labels` | blob, a JSON list |
| `is_lifted`, `removal_held` | tinyint 3, default 0 |
| `end_date` | bigint, unsigned, default 0: a 100-year ban ends after 2106, which an int can't hold |
| every other date, `lease_until`, `cursor_start`, `read_started`, `api_key_id` | int, default 0 |

Add one key the spec doesn't list, for the Deported notice's query: (`punishment_type`, `is_lifted`, `end_date`).

- [ ] In `install.spec.js`, change "seven tables exist" to nine, adding `xf_mcn_craftlink_punishment` and `xf_mcn_craftlink_punishment_sync` in sorted order, and add:

```js
check('one row per punishment of a source', uniques('xf_mcn_craftlink_punishment'), ['PRIMARY', 'source_source_id']);
for (const [id, from] of [['viewPunishments', 'viewWarning'], ['viewPunishmentStaff', 'viewWarning'], ['viewDeportedNotice', 'view']]) {
  // Only that nobody was left out: the other tests give these permissions to users of their own.
  check(`everyone with ${from} got ${id}`,
    sql(`SELECT COUNT(*) FROM xf_permission_entry w LEFT JOIN xf_permission_entry p ON p.user_group_id=w.user_group_id AND p.user_id=w.user_id AND p.permission_group_id='mcnCraftlink' AND p.permission_id='${id}' AND p.permission_value='allow' WHERE w.permission_group_id='general' AND w.permission_id='${from}' AND w.permission_value='allow' AND p.permission_id IS NULL`), '0');
}
check('the permissions are offered when appointing a moderator',
  sql("SELECT g.is_moderator FROM xf_permission p JOIN xf_permission_interface_group g USING (interface_group_id) WHERE p.permission_id='viewPunishments'"), '1');
```

- [ ] Run `npx playwright test install`. Expect FAIL: the two tables are missing.
- [ ] Implement in `Setup.php`:
  - `protected function createPunishmentTables(): void`, called at the end of `installStep1` and by `upgrade20070Step1`.
  - `protected function applyPunishmentPermissions(): void`, which calls `applyGlobalPermission('mcnCraftlink', $id, 'general', 'viewWarning')` for the two portal permissions, and `applyGlobalPermission('mcnCraftlink', 'viewDeportedNotice', 'general', 'view')`, because everyone sees the notice; called by `installStep2` and `upgrade20070Step2`.
  - No `postUpgrade`: importing the new permissions already rebuilds everyone's, after these steps have run.
  - `uninstallStep1` drops both tables.
- [ ] Add `<interface_group interface_group_id="mcnCraftlinkModerator" display_order="65571" is_moderator="1"/>`, and the two portal permissions as `flag`s in it, `display_order` 10 and 20. `viewDeportedNotice` is a `flag` in the existing `mcnCraftlink` group, `display_order` 20.
- [ ] Add the phrases:

| Phrase | Text |
|---|---|
| `permission_interface.mcnCraftlinkModerator` | CraftLink moderator permissions |
| `permission.mcnCraftlink_viewPunishments` | View punishments |
| `permission.mcnCraftlink_viewPunishmentStaff` | View who gave punishments |
| `permission.mcnCraftlink_viewDeportedNotice` | View Deported notices |

- [ ] Add both tables to `reset.sh` and `TestCase.php`.
- [ ] `python3 xenforo/build.py`, then `php cmd.php xf-addon:upgrade MinecraftCitiesNetwork/craftlink -n --force` and `php cmd.php xf:run-jobs` in `$DF/www`. This is a real 0.1.5 to 0.2.0 upgrade. Don't uninstall first.
- [ ] Run `npx playwright test install`, the data check and PHPUnit. Expect PASS.
- [ ] Look at ACP > Groups & permissions for the Moderating group and at the moderator editor: the two portal permissions show on both. View Deported notices is allowed for the Registered and Unregistered groups.
- [ ] Commit: `Add-on: tables and permissions for punishments`

---

## Task 3: Store punishments

**Files:**
- Create: `Repository/PunishmentRepository.php`, `Api/Controller/Punishments.php`, `xenforo/php-tests/tests/Feature/Api/PunishmentsBatchTest.php`
- Modify: `Api/Controller/CraftLink.php` (`'features' => ['batch', 'punishments']`), `_data/routes.xml`, `xenforo/dev/phrases.json`, `xenforo/php-tests/tests/TestCase.php`, `xenforo/dev/e2e/api_http.spec.js` and `xenforo/php-tests/tests/Feature/Api/LinkCodesTest.php` where they check `features`

**Interfaces:**
```php
class PunishmentRepository extends Repository {
	public const TABLE = 'xf_mcn_craftlink_punishment';
	public const SOURCES = ['libertybans'];
	public const TYPES = ['ban', 'mute', 'warn', 'kick', 'deportation'];
	/**
	 * Stores one punishment as the contract sends it. Returns null, or the code of why not.
	 * @param bool $fromHolder whether the server syncing punishments sent it. Any other server's report may be old.
	 */
	public function store(string $source, array $item, bool $fromHolder): ?string;
	/** @param int[] $sourceIds */
	public function remove(string $source, array $sourceIds): void;
}
```
- Route: `<route route_type="api" route_prefix="craftlink" sub_name="punishments" format="punishments/" controller="MinecraftCitiesNetwork\craftlink:Punishments"/>`
- `TestCase` gains `protected const INSTANCE = '7d9f3c52-1f0e-4a57-9d0b-3a1f0c9b8e21';` and this helper:

```php
/** A punishment as a game server sends it. */
protected static function punishment(int $id, array $changes = []): array
{
	return $changes + ['id' => $id, 'type' => 'ban', 'uuid' => self::NOTCH, 'name' => 'Notch', 'reason' => 'Griefing',
		'staff_uuid' => self::JEB, 'staff_name' => 'jeb_', 'started_at' => 1798761600, 'ends_at' => null,
		'lifted' => false, 'lifted_at' => null, 'lifted_by_uuid' => null, 'lifted_by_name' => null];
}
```

- [ ] Write `PunishmentsBatchTest` (`actingAsServer()` in `setUp`):

```php
private function send(array $punishments, array $extra = [])
{
	return $this->api('POST', 'punishments/batch',
		$extra + ['source' => 'libertybans', 'instance_id' => self::INSTANCE, 'punishments' => $punishments]);
}

private function codes(array $punishments): array
{
	return array_column($this->apiBody($this->send($punishments))['results'], 'code');
}

private function row(int $id): array
{
	return \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment WHERE source_id = ?', $id);
}

public function test_the_contract_sample_is_stored(): void
{
	$sample = json_decode(file_get_contents(dirname(__DIR__, 5) . '/contract/v1/punishments-batch.request.json'), true);
	$this->assertSame([null, null], $this->codes($sample['punishments']));
	$this->assertSame(['deportation', 'Alt account', 1801353600, 0],
		[$this->row(42)['punishment_type'], $this->row(42)['reason'], (int) $this->row(42)['end_date'], (int) $this->row(42)['is_lifted']]);
	$this->assertSame([1, 1798765200, 'Notch', 'Console', ''],
		[(int) $this->row(43)['is_lifted'], (int) $this->row(43)['lifted_date'], $this->row(43)['lifted_by_name'], $this->row(43)['staff_name'], $this->row(43)['minecraft_name']]);
}

public function test_sending_the_same_punishment_twice_keeps_one_row(): void
{
	$this->codes([self::punishment(1)]);
	$first = $this->row(1);
	$this->codes([self::punishment(1)]);
	$this->assertSame($first, $this->row(1));
	$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
}

public function test_a_report_without_names_never_clears_known_ones(): void
{
	$this->codes([self::punishment(1, ['lifted' => true, 'lifted_at' => 1798765200, 'lifted_by_uuid' => self::JEB, 'lifted_by_name' => 'jeb_'])]);
	$this->codes([self::punishment(1, ['name' => null, 'staff_uuid' => null, 'staff_name' => null, 'lifted' => true])]);
	$row = $this->row(1);
	$this->assertSame(['Notch', self::JEB, 'jeb_', 1798765200, self::JEB, 'jeb_'],
		[$row['minecraft_name'], $row['staff_uuid'], $row['staff_name'], (int) $row['lifted_date'], $row['lifted_by_uuid'], $row['lifted_by_name']]);
}

public function test_a_punishment_wrongly_marked_lifted_can_be_opened_again(): void
{
	$this->codes([self::punishment(1, ['lifted' => true])]);
	$this->codes([self::punishment(1)]);
	$this->assertSame(0, (int) $this->row(1)['is_lifted']);
}

public function test_a_deportation_is_never_turned_back_into_a_mute(): void
{
	$this->codes([self::punishment(1, ['type' => 'deportation', 'reason' => 'Alt account', 'ends_at' => 1801353600])]);
	$this->codes([self::punishment(1, ['type' => 'mute', 'reason' => 'Deportation: Alt account (Expiry: x)', 'ends_at' => 1801440000, 'lifted' => true])]);
	$row = $this->row(1);
	$this->assertSame(['deportation', 'Alt account', 1801440000, 1],
		[$row['punishment_type'], $row['reason'], (int) $row['end_date'], (int) $row['is_lifted']]);
}

public function test_a_mute_becomes_a_deportation(): void
{
	$this->codes([self::punishment(1, ['type' => 'mute', 'reason' => 'Deportation: Alt account (Expiry: None)'])]);
	$this->codes([self::punishment(1, ['type' => 'deportation', 'reason' => 'Alt account'])]);
	$this->assertSame(['deportation', 'Alt account'], [$this->row(1)['punishment_type'], $this->row(1)['reason']]);
}

public function test_a_hundred_year_ban_is_stored(): void
{
	$this->assertSame([null], $this->codes([self::punishment(1, ['ends_at' => 4954435200])]));
	$this->assertSame(4954435200, (int) $this->row(1)['end_date']);
}

public function test_control_characters_are_removed_from_a_reason(): void
{
	$this->assertSame([null], $this->codes([self::punishment(1, ['reason' => "Grie\x07fing"])]));
	$this->assertSame('Griefing', $this->row(1)['reason']);
}

public function test_a_bad_punishment_holds_up_no_one(): void
{
	$this->assertSame(['craftlink_invalid_punishment', 'craftlink_invalid_uuid', 'craftlink_invalid_punishment', 'craftlink_invalid_punishment', null], $this->codes([
		self::punishment(1, ['type' => 'fine']), self::punishment(2, ['uuid' => 'x']), self::punishment(0),
		self::punishment(4, ['started_at' => 'yesterday']), self::punishment(5),
	]));
}

public function test_a_malformed_request_is_refused_whole(): void
{
	foreach ([[], array_fill(0, 51, self::punishment(1)), ['a' => self::punishment(1)], ['text']] AS $punishments)
	{
		$this->assertApiError($this->send($punishments), 400, 'craftlink_invalid_batch');
	}
	$this->assertApiError($this->send([self::punishment(1)], ['source' => 'other']), 400, 'craftlink_invalid_batch');
	$this->assertApiError($this->send([self::punishment(1)], ['instance_id' => 'x']), 400, 'craftlink_invalid_batch');
	$this->assertSame(0, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
}
```

- [ ] Run `vendor/bin/phpunit --filter PunishmentsBatchTest`. Expect FAIL: the route doesn't exist.
- [ ] Implement `store()`: read the row `FOR UPDATE`, merge, then write it, all through `$db->executeTransaction(..., AbstractAdapter::ALLOW_DEADLOCK_RERUN)`. Two servers adding new punishments at once can deadlock, and the loser must try again.
  - Clean the reason with the app's input filterer (`'str'`), because `$this->request->get()` skips it. Without that, an emoji can't be stored on a forum without `fullUnicode`.
  - Set `report_date` to `\XF::$time` on every report.
  - With `$fromHolder` false and a row already there, only fill in what is missing (names, staff, who lifted it and when), mark it lifted, or turn a mute into a deportation with its reason and end date. Never open it again or change anything else. In this task the controller passes true; Task 4 passes the lease check.
  - Take every value from the report, except: a null name, staff or lifted detail keeps the stored one, and an existing `deportation` reported as a `mute` keeps its type and reason.
  - `ends_at` null is stored as 0. `lifted_date` and `lifted_by_*` are kept when a punishment is opened again; pages read them only when `is_lifted` is 1.
  - Names are checked with `MinecraftId::name()`. An invalid player name is stored as `''`, not refused, because history can hold odd ones. `Console` passes the check.
- [ ] Implement `actionPostBatch()`. It doesn't use `isBatch()`, which refuses an empty list. `punishments` and `removed` are each absent or a list of up to 50, and at least one part of the request must hold something. An exception while storing is logged and becomes `craftlink_report_failed`, as in `Players::actionPostGroupsBatch()`. The error text is a new phrase, `mcn_craftlink_invalid_punishments`: "The punishments request is malformed."
- [ ] Refresh the forum. Run PHPUnit and `npx playwright test api_http`. Expect PASS.
- [ ] Commit: `Add-on: store punishments sent by game servers`

---

## Task 4: The lease, the cursor and full reads

**Files:**
- Create: `Repository/PunishmentSyncRepository.php`, `xenforo/php-tests/tests/Feature/Api/PunishmentsLeaseTest.php`
- Modify: `Api/Controller/Punishments.php`, `Repository/PunishmentRepository.php`, `xenforo/dev/phrases.json`, `xenforo/dev/e2e/api_http.spec.js`

**Interfaces:**
```php
class PunishmentSyncRepository extends Repository {
	public const TABLE = 'xf_mcn_craftlink_punishment_sync';
	public const LEASE_SECONDS = 90;
	public const PROTECT_FROM = 20;
	/** @param string[] $labels  @return array{granted: bool, lease_seconds: int, cursor: ?array, full_read: bool} */
	public function lease(string $source, int $apiKeyId, string $instanceId, array $labels): array;
	public function holds(string $source, int $apiKeyId, string $instanceId): bool;
	// Both check the holder again under the row's lock, and do nothing if it has changed.
	public function moveCursor(string $source, int $apiKeyId, string $instanceId, int $startedAt, int $id): void;
	/** Ends a full read: deletes what it didn't find, unless that would be 20 or more and over half. */
	public function finishFullRead(string $source, int $apiKeyId, string $instanceId): void;
	/** The next read starts from the beginning. Ends the holder's claim, so a batch on its way can't undo it. */
	public function restartRead(string $source): void;
	public function state(string $source): ?array;
}
// PunishmentRepository gains:
/** @return array{punishments: array, more: bool} */
public function open(string $source, int $after, int $limit = 500): array;
```

- [ ] Write `PunishmentsLeaseTest`. Server A is `actingAsServer(900001)` with `INSTANCE`; server B is `actingAsServer(900002)` with another UUID.

```php
private function lease(string $instance = self::INSTANCE, array $labels = []): array
{
	return $this->apiBody($this->api('POST', 'punishments/lease',
		['source' => 'libertybans', 'instance_id' => $instance, 'labels' => $labels]));
}

private function batch(array $body, string $instance = self::INSTANCE)
{
	return $this->api('POST', 'punishments/batch', $body + ['source' => 'libertybans', 'instance_id' => $instance]);
}

public function test_the_first_server_gets_the_lease_and_a_second_waits_until_it_runs_out(): void
{
	$this->assertSame(['granted' => true, 'lease_seconds' => 90, 'cursor' => null, 'full_read' => true], $this->lease());
	$this->actingAsServer(900002);
	$this->assertFalse($this->lease(self::OTHER)['granted']);
	\XF::db()->update('xf_mcn_craftlink_punishment_sync', ['lease_until' => \XF::$time - 1], '1=1');
	$this->assertTrue($this->lease(self::OTHER)['granted']);
}

public function test_a_new_holder_carries_on_from_the_cursor(): void
{
	$this->lease();
	$this->apiBody($this->batch(['cursor' => ['started_at' => 1798761600, 'id' => 43]]));
	\XF::db()->update('xf_mcn_craftlink_punishment_sync', ['lease_until' => \XF::$time - 1], '1=1');
	$this->actingAsServer(900002);
	$this->assertSame(['started_at' => 1798761600, 'id' => 43], $this->lease(self::OTHER)['cursor']);
}

public function test_only_the_holder_may_send_a_cursor_an_end_or_removals(): void
{
	$this->lease();
	$this->actingAsServer(900002);
	foreach ([['cursor' => ['started_at' => 1, 'id' => 1]], ['history_end' => true], ['removed' => [1]]] AS $part)
	{
		$reply = $this->batch($part + ['punishments' => [self::punishment(7)]], self::OTHER);
		$this->assertApiError($reply, 409, 'craftlink_lease_not_held');
	}
	$this->assertSame(0, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
	$this->assertSame([null], array_column($this->apiBody($this->batch(['punishments' => [self::punishment(7)]], self::OTHER))['results'], 'code'));
}

public function test_the_holder_may_send_only_a_cursor_only_an_end_or_only_removals(): void
{
	$this->lease();
	$this->apiBody($this->batch(['punishments' => [self::punishment(1), self::punishment(2)]]));
	foreach ([['cursor' => ['started_at' => 5, 'id' => 9]], ['history_end' => true], ['removed' => [1]]] AS $part)
	{
		$this->assertSame([], $this->apiBody($this->batch($part))['results']);
	}
	$this->assertSame('2', (string) $this->dbValue('SELECT GROUP_CONCAT(source_id) FROM xf_mcn_craftlink_punishment'));
}

public function test_a_late_report_from_another_server_never_reopens_or_rewrites_a_punishment(): void
{
	$this->lease();
	$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true, 'reason' => 'New'])]]));
	$this->actingAsServer(900002);
	$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['reason' => 'Old', 'ends_at' => 1801353600])]], self::OTHER));
	$row = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment');
	$this->assertSame([1, 'New', 0], [(int) $row['is_lifted'], $row['reason'], (int) $row['end_date']]);
}

public function test_another_server_can_say_who_lifted_a_punishment(): void
{
	$this->lease();
	$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true])]]));
	$this->actingAsServer(900002);
	$this->apiBody($this->batch(['punishments' => [self::punishment(1, ['lifted' => true, 'lifted_at' => 1798765200, 'lifted_by_uuid' => self::JEB, 'lifted_by_name' => 'jeb_'])]], self::OTHER));
	$row = \XF::db()->fetchRow('SELECT * FROM xf_mcn_craftlink_punishment');
	$this->assertSame([1798765200, 'jeb_'], [(int) $row['lifted_date'], $row['lifted_by_name']]);
}

public function test_a_full_read_deletes_what_it_did_not_find(): void
{
	$this->lease();
	$this->apiBody($this->batch(['punishments' => [self::punishment(1), self::punishment(2)]]));
	\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], 'source_id = 1');
	$this->apiBody($this->batch(['history_end' => true]));
	$this->assertSame('2', (string) $this->dbValue('SELECT GROUP_CONCAT(source_id) FROM xf_mcn_craftlink_punishment'));
	$this->assertFalse($this->lease()['full_read']);
}

public function test_a_full_read_that_would_delete_most_punishments_deletes_none(): void
{
	// 20 missing of 39 is over half; 20 missing of 40 is not.
	foreach ([[19, 39, 1], [20, 20, 0]] AS [$found, $left, $held])
	{
		\XF::db()->delete('xf_mcn_craftlink_punishment', '1=1');
		\XF::db()->delete('xf_mcn_craftlink_punishment_sync', '1=1');
		$this->lease();
		$this->apiBody($this->batch(['punishments' => array_map(fn($id) => self::punishment($id), range(1, 20 + $found))]));
		\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], 'source_id <= 20');
		$this->apiBody($this->batch(['history_end' => true]));
		$this->assertSame($left, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
		$this->assertSame($held, (int) $this->dbValue('SELECT removal_held FROM xf_mcn_craftlink_punishment_sync'));
	}
}

public function test_a_reset_stops_a_batch_that_was_on_its_way(): void
{
	$this->lease();
	$this->apiBody($this->batch(['punishments' => [self::punishment(1)]]));
	\XF::db()->update('xf_mcn_craftlink_punishment', ['report_date' => \XF::$time - 100], '1=1');
	\XF::repository('MinecraftCitiesNetwork\craftlink:PunishmentSyncRepository')->restartRead('libertybans');
	$this->assertApiError($this->batch(['cursor' => ['started_at' => 5, 'id' => 9], 'history_end' => true]), 409, 'craftlink_lease_not_held');
	$this->assertSame(1, (int) $this->dbValue('SELECT COUNT(*) FROM xf_mcn_craftlink_punishment'));
	$this->assertSame(['granted' => true, 'lease_seconds' => 90, 'cursor' => null, 'full_read' => true], $this->lease());
}

public function test_a_label_seen_for_the_first_time_restarts_the_read_once(): void
{
	$this->lease();
	$this->apiBody($this->batch(['cursor' => ['started_at' => 5, 'id' => 9], 'history_end' => true]));
	$this->assertSame([null, true], [$this->lease(self::INSTANCE, ['deportation'])['cursor'], $this->lease(self::INSTANCE, ['deportation'])['full_read']]);
	$this->apiBody($this->batch(['cursor' => ['started_at' => 5, 'id' => 9]]));
	$this->assertSame(['started_at' => 5, 'id' => 9], $this->lease(self::INSTANCE, ['deportation'])['cursor']);
}

public function test_the_open_list_leaves_out_kicks_and_lifted_and_expired_punishments(): void
{
	$this->apiBody($this->batch(['punishments' => [
		self::punishment(1), self::punishment(2, ['type' => 'kick']), self::punishment(3, ['lifted' => true]),
		self::punishment(4, ['ends_at' => \XF::$time - 5]), self::punishment(5, ['ends_at' => \XF::$time + 500]),
	]]));
	$body = $this->apiBody($this->api('GET', 'punishments/open', ['source' => 'libertybans', 'after' => 0]));
	$this->assertSame([[1, 5], false], [array_column($body['punishments'], 'id'), $body['more']]);
	$body = $this->apiBody($this->api('GET', 'punishments/open', ['source' => 'libertybans', 'after' => 1]));
	$this->assertSame([5], array_column($body['punishments'], 'id'));
}
```
Declare `private const OTHER = '11111111-2222-4333-8444-555555555555';`.

- [ ] Run `vendor/bin/phpunit --filter PunishmentsLeaseTest`. Expect FAIL: no such action.
- [ ] Implement:
  - `lease()`: `INSERT IGNORE` the row (`read_started` = now) on its own, then `SELECT … FOR UPDATE` in a transaction, so two servers asking at once can't both get it. Grant it when `lease_until` is past, when `instance_id` is `''`, or when the key and the instance are the holder's. On a grant, if `$labels` has one not stored yet, store the union and restart the read.
  - `restartRead()`: clears the cursor, sets `read_started` to now, `removal_held` to 0 and `instance_id` to `''`. It leaves `lease_until` and `api_key_id`, which the ACP page shows. When `lease()` calls it for a new label, the holder is written afterwards, so that server keeps the lease.
  - The cursor is null when `cursor_id` is 0.
  - `finishFullRead()` does nothing when `read_started` is 0. Otherwise it applies the protection, sets `removal_held`, and sets `read_started` to 0. "Didn't find" means `report_date < read_started`.
  - `actionPostBatch()` checks the lease before storing anything, and passes the result to `store()`. `PunishmentsBatchTest::setUp()` now takes the lease first, because its tests send as the holder. It then stores, removes, moves the cursor and finishes the read, in that order. When any result is `craftlink_report_failed`, it ignores `history_end`: the read did find that punishment, and must not delete it. Add a PHPUnit test for this, with a repository whose `store()` throws for one ID.
  - Phrase `mcn_craftlink_lease_not_held`: "Another game server is syncing punishments."
- [ ] In `api_http.spec.js`, add a check that each sample request gets a reply with the same keys and types as its sample response, as the file does for the other calls (for the open list, first store a permanent ban with ID 41), and that two servers asking for the lease at once get exactly one grant.
- [ ] Refresh the forum. Run PHPUnit and `npx playwright test api_http`. Expect PASS.
- [ ] Commit: `Add-on: one game server at a time syncs punishments`

---

## Task 5: The portal and player pages

**Files:**
- Create: `Entity/Punishment.php`, `Pub/Controller/Punishments.php`, `_data/navigation.xml`; in `xenforo/dev/templates/public/`: `mcn_craftlink_punishments.html`, `mcn_craftlink_punishment_player.html`, `mcn_craftlink_punishment_macros.html`; `xenforo/php-tests/tests/Feature/PunishmentTest.php`, `xenforo/dev/e2e/punishments.spec.js`
- Modify: `Repository/PunishmentRepository.php`, `XF/Entity/User.php`, `_data/routes.xml`, `xenforo/dev/templates/public/mcn_craftlink.less`, `xenforo/dev/phrases.json`, `xenforo/dev/e2e/Dev.php`, `xenforo/dev/e2e/lib.js`

**Interfaces:**
```php
class Punishment extends Entity {                       // shortName MinecraftCitiesNetwork\craftlink:Punishment
	public function getState(): string;                  // '' for a kick, else 'lifted', 'expired' or 'active'
	public function getPlayerName();                     // the name in the punishment, else the linked name, else phrase "Unknown player"
	public function getHeadUrl(int $size): string;
	public function getLength();                         // '' for a kick, "Permanent", or such as "7 days"
	// relation Link: TO_ONE to craftlink:Link on minecraft_uuid
}
// XF\Entity\User
public function canViewCraftLinkPunishments(): bool;     // mcnCraftlink.viewPunishments
public function canViewCraftLinkPunishmentStaff(): bool; // mcnCraftlink.viewPunishmentStaff
// PunishmentRepository
public function findForList(): Finder;                   // newest first (start_date, then source_id), with Link
/** @param array{name?: string, type?: string, state?: string} $filters unknown values are ignored */
public function applyFilters(Finder $finder, array $filters): Finder;
```
- Routes: `punishments` (no `format` attribute, because XenForo doesn't export an empty one and the data check would fail) and `punishments` with `sub_name="player"`, `format="player/:str&lt;minecraft_uuid&gt;/"`. Both use the controller `MinecraftCitiesNetwork\craftlink:Punishments`, both have `context="mcnCraftlinkPunishments"`, which marks the navigation entry as selected, and the second has `action_prefix="player"`.
- Macro `mcn_craftlink_punishment_macros::list` with `arg-punishments="!"`, `arg-showStaff="!"`, `arg-showPlayer="{{ true }}"`, `arg-canOpenPlayer="{{ true }}"`
- `Dev::makeModerator(string $name, string $permissions)`: makes the user and gives them these `mcnCraftlink` permissions (comma-separated, or none), then rebuilds their permissions. `lib.js` gains `addPunishment(id, values)`, which inserts a row with the defaults of `TestCase::punishment()`.

- [ ] Write `PunishmentTest`:

```php
public static function states(): array
{
	return [
		'kick' => [['punishment_type' => 'kick'], '', ''],
		'permanent' => [[], 'active', 'Permanent'],
		'running' => [['start_date' => -86400, 'end_date' => 6 * 86400], 'active', '7 days'],
		'ran out' => [['start_date' => -7200, 'end_date' => -3600], 'expired', '1 hour'],
		'lifted before its end' => [['start_date' => -60, 'end_date' => 3600, 'is_lifted' => 1], 'lifted', '1 hour'],
		'lifted, and its end has passed since' => [['start_date' => -7200, 'end_date' => -3600, 'is_lifted' => 1], 'lifted', '1 hour'],
	];
}
```
  The provider's dates are offsets from `\XF::$time`, except a missing or 0 `end_date`. Assert `getState()` and `(string) getLength()`. Lengths use the largest whole unit of days, hours or minutes, with a minimum of 1 minute. Add `test_deleting_a_member_keeps_their_punishments`, built like `UserDeleteTest`.

- [ ] Write `punishments.spec.js`. Seed:

| ID | Player | Type | Other |
|---|---|---|---|
| 1 | Notch, linked to `cl_player` | ban | reason `<b>x</b> [b]y[/b]` |
| 2 | Notch | mute | lifted by `jeb_` |
| 3 | Jeb, not linked | warn | expired |
| 4 | Jeb | kick | |
| 5 | A UUID without a name | deportation | permanent |
| 6 to 32 | `Filler`, one UUID | ban | older than the rest |

  Checks, each its own `check(...)`:
  - a guest, and a member without the permission, get 403 on both pages and see no **Punishments** entry in the navigation
  - a moderator (`cl_mod`, all three permissions) sees the navigation entry, 25 rows, and page 2 with 7
  - the reason shows literally as `<b>x</b> [b]y[/b]`, and no `b` element is inside it
  - `name=not` finds only Notch. After `cl_player`'s link is renamed to `Renamed`, `name=ren` finds the same two
  - `name=%` finds nothing, so typed wildcards are escaped
  - `type=mute`, `state=lifted`, `state=expired` and `state=active` each show the right rows, and no kick appears under any state
  - the filters are kept when moving to page 2
  - row 5 says "Unknown player" and links to `punishments/player/<uuid>/`
  - Notch's player page has a link to `cl_player`'s profile, and Jeb's has none
  - a player page for an unknown UUID is a 404
  - **Punishments** is the selected navigation entry on both pages, and the player page has a breadcrumb to the portal
  - `cl_mod2`, with only `viewPunishments`, sees no `jeb_` anywhere in the HTML
  - both pages have `<meta name="robots" content="noindex"`
  - no JavaScript errors and no new server errors
- [ ] Run both. Expect FAIL: no entity, and 404s.
- [ ] Implement the entity, finder and controller. `applyFilters` for a name uses `whereOr` over the punishment's own name and `Link.minecraft_name`, with `$finder->escapeLike($name, '?%')`. The state filters match `getState()`:

| State | Condition |
|---|---|
| lifted | `is_lifted = 1`, not a kick |
| expired | `is_lifted = 0`, not a kick, `end_date` between 1 and now |
| active | `is_lifted = 0`, not a kick, `end_date` 0 or later than now |

- [ ] Add the navigation entry: `navigation_id="mcnCraftlinkPunishments"`, `display_order="650"` (after Members), `navigation_type_id="basic"`, `enabled="1"`, with `{"link":"{{ link('punishments') }}","display_condition":"$xf.visitor.canViewCraftLinkPunishments()","extra_attributes":[]}`. Its phrase is `nav.mcnCraftlinkPunishments`: "Punishments".
- [ ] Write the row macro:

```html
<xf:macro id="list" arg-punishments="!" arg-showStaff="!" arg-showPlayer="{{ true }}" arg-canOpenPlayer="{{ true }}">
	<xf:css src="mcn_craftlink.less" />
	<xf:foreach loop="$punishments" value="$punishment">
		<xf:set var="$state" value="{{ $punishment.getState() }}" />
		<div class="block-row mcnCraftlinkPunishment">
			<xf:if is="$showPlayer">
				<div class="mcnCraftlinkPunishment-player">
					<img class="mcnCraftlinkPlayer-head" src="{{ $punishment.getHeadUrl(24) }}" width="24" height="24" alt="" loading="lazy" />
					<xf:if is="$canOpenPlayer">
						<a href="{{ link('punishments/player', $punishment) }}">{{ $punishment.getPlayerName() }}</a>
					<xf:else />
						{{ $punishment.getPlayerName() }}
					</xf:if>
				</div>
			</xf:if>
			<div class="mcnCraftlinkPunishment-what">
				<strong>{{ phrase_dynamic('mcn_craftlink_punishment_' . $punishment.punishment_type) }}</strong>
				<xf:if is="$punishment.reason">{$punishment.reason}</xf:if>
			</div>
			<ul class="listInline listInline--bullet mcnCraftlinkPunishment-meta">
				<li><xf:date time="{$punishment.start_date}" /></li>
				<xf:if is="$punishment.getLength()"><li>{{ $punishment.getLength() }}</li></xf:if>
				<xf:if is="$showStaff && $punishment.staff_name"><li>{{ phrase('mcn_craftlink_punishment_by', {'name': $punishment.staff_name}) }}</li></xf:if>
				<xf:if is="$showStaff && $state == 'lifted' && $punishment.lifted_by_name"><li>{{ phrase('mcn_craftlink_punishment_lifted_by', {'name': $punishment.lifted_by_name}) }}</li></xf:if>
			</ul>
			<div class="mcnCraftlinkPunishment-state">
				<xf:if is="$state"><span class="label {{ $state == 'active' ? 'label--red' : 'label--subtle' }}">{{ phrase_dynamic('mcn_craftlink_punishment_' . $state) }}</span></xf:if>
			</div>
		</div>
	</xf:foreach>
</xf:macro>
```
  In the LESS, `.mcnCraftlinkPunishment` is a grid of three columns: player (180px), then what with meta under it, then state. The row's own clearfix is hidden, because it would take up cells, and the reason has `overflow-wrap: anywhere`. Below `@xf-responsiveMedium`, player and state share the first line, then what and meta, each at full width. Without the player column (player page and profile tab), it has two columns.
- [ ] The portal's filters are one line above the list: the name box, the type and state selects, and a **Search** button, in a plain GET form without the `ajax` attribute. Use `<xf:pagenav>` with the filters as its params, and "No punishments found." when empty. Put `<xf:head option="metaNoindex"><meta name="robots" content="noindex" /></xf:head>` on both pages.
- [ ] Add the phrases: the five types (Ban, Mute, Warning, Kick, Deportation), the three states, `_by` ("By {name}"), `_lifted_by` ("Lifted by {name}"), Unknown player, Permanent, singular and plural day, hour and minute, the filter labels and the empty text.
- [ ] Refresh the forum. Run the data check, PHPUnit and `npx playwright test punishments`. Expect PASS.
- [ ] Take `shots()` of the portal and a player page as `cl_mod`, and **look at every image**: 390, 1280, 1600, 1920, 2560, full width and dark.
- [ ] Commit: `Add-on: punishments portal and player pages`

---

## Task 6: Profile tab and Deported notice

**Files:**
- Create: `xenforo/dev/templates/public/mcn_craftlink_punishment_member.html`, `xenforo/php-tests/tests/Feature/DeportedNoticeTest.php`
- Modify: `XF/Pub/Controller/MemberController.php`, `XF/Entity/User.php`, `Entity/Link.php`, `Repository/PunishmentRepository.php`, `mcn_craftlink_player_macros.html`, `mcn_craftlink.less`, `_data/template_modifications.xml`, `phrases.json`, `xenforo/dev/e2e/punishments.spec.js`, `xenforo/dev/e2e/display.spec.js`

**Interfaces:**
```php
// XF\Entity\User, asked of the member being viewed
public function canViewCraftLinkHistory(): bool;   // linked, and the visitor is this member or may view punishments
public function hasCraftLinkHistory(): bool;       // canViewCraftLinkHistory(), and there is at least one punishment
// Entity\Link
/** Null when not deported or the visitor may not know; 0 without an end date; else when it ends. */
public function getDeportedUntil(): ?int;
// PunishmentRepository
/** @return array<string, int> end date (0 = none) by UUID, of every linked player deported now. Queried once per page. */
public function deportedPlayers(): array;
```

- [ ] Write `DeportedNoticeTest`. `actingAsMember([], ['general' => ['view' => true], 'mcnCraftlink' => ['viewDeportedNotice' => true]])` holds the permission. Cases, each asserting `getDeportedUntil()`:
  - an expired deportation and a current one on one player: the current one's end date
  - two current ones, one without an end date: `0`
  - only a lifted one: `null`. Only an expired one: `null`. Only a mute: `null`
  - a current one, but the visitor lacks the permission: `null`
  - the punished player isn't linked: they aren't in `deportedPlayers()`
- [ ] Add to `punishments.spec.js`:
  - `cl_player` sees their own tab with both rows and without `jeb_`. `cl_other` sees no tab, and gets 403 at `members/<id>/punishments`. `cl_mod` sees the tab.
  - a linked member without punishments has no tab
  - with 26 punishments, page 2 of `members/<id>/punishments` has 1 row
  - the tab opens by a click, without leaving the profile
  - `members/<id>/punishments`, opened directly, has the noindex tag
- [ ] Add a second test to `display.spec.js`, with a thread of its own, because the first one expects a single head per page. `Dev::reply(string $threadId, string $name)` is new and posts a reply through `XF:Thread\Replier`. `cl_player` (deported) starts the thread, and `cl_other` (linked, not deported) replies.
  - `cl_mod` sees exactly one notice, under `cl_player`'s name, linking to the player page
  - it also shows on the profile and in the hover card
  - `cl_other`, a guest and `cl_player` each see it too, without a link
  - the reason isn't in the thread's HTML
- [ ] Run all three. Expect FAIL.
- [ ] Implement `deportedPlayers()` as one query joining `xf_mcn_craftlink_link`, kept in a property of the repository, which XenForo creates once per request. `getDeportedUntil()` checks the permission first, so the query never runs for people who can't see the notice.
- [ ] Add the notice to the existing `player` macro, after its closing `</div>`. The macro already appears beside posts and direct messages, on profiles and in hover cards, so no new template modification is needed for it:

```html
<xf:set var="$deportedUntil" value="{{ $user.CraftLink.getDeportedUntil() }}" />
<xf:if is="$deportedUntil !== null">
	<div class="mcnCraftlinkDeported {$class}">
		<xf:if is="$xf.visitor.canViewCraftLinkPunishments()">
			<a href="{{ link('punishments/player', $user.CraftLink) }}" class="labelLink"><span class="label label--red">
				<xf:macro id="deported_text" arg-until="{$deportedUntil}" /></span></a>
		<xf:else />
			<span class="label label--red"><xf:macro id="deported_text" arg-until="{$deportedUntil}" /></span>
		</xf:if>
	</div>
</xf:if>
```
  In `mcn_craftlink.less`, `.mcnCraftlinkDeported.mcnCraftlinkPlayer--message` has `text-align: center`, and so does the label inside it, because a label with a date takes two lines beside a post. At `@xf-messageSingleColumnWidth` and below it is `text-align: left`, like the name badge.
  `deported_text` prints `mcn_craftlink_deported` ("Deported"), or `mcn_craftlink_deported_until` ("Deported until {date}") with `date($until)`.
- [ ] Add `actionPunishments(ParameterBag $params)` to `MemberController`: `assertViewableUser($params->user_id, [], true)`, no permission unless `canViewCraftLinkHistory()`, 25 per page. Add two modifications of `member_view`: the tab link before `<!--[XF:tabs:end]-->`, and the pane before `<!--[XF:tab_panes:end]-->`, both under `$user.hasCraftLinkHistory()` and built like XenForo's own Warnings tab, with `rel="nofollow"` on the link. The tab's template has the noindex tag too.
- [ ] Refresh the forum. Run the data check, PHPUnit and `npx playwright test punishments display`. Expect PASS.
- [ ] Take `shots()` of the thread and the profile tab, and look at every image. Look at the notice on a profile and in a hover card with a profile banner too, where XenForo recolours links. At 390, the notice must not push the post's header onto extra lines more than the name badge does.
- [ ] Commit: `Add-on: Punishments tab on profiles and a Deported notice`

---

## Task 7: Read all punishments again

**Files:**
- Create: `Admin/Controller/Punishments.php`, `xenforo/dev/templates/admin/mcn_craftlink_punishments.html`, `xenforo/dev/e2e/acp_punishments.spec.js`
- Modify: `_data/routes.xml` (admin `craftlink-punishments`), `_data/admin_navigation.xml`, `phrases.json`

**Interfaces:** uses `PunishmentSyncRepository::state()` and `restartRead()`.

- [ ] Write `acp_punishments.spec.js`:
  - without a sync row, the page says "No game server has sent punishments yet." and has no button
  - with one, it names the key "CraftLink test A" and the time of its last sync (`lease_until` minus 90 seconds)
  - pressing **Read all punishments again** clears the cursor and sets `read_started`, checked with `sql()`
  - while `read_started` is set, it says "Reading all punishments."
  - with `removal_held = 1`, it says "The last full read found fewer than half of the punishments here, so none were deleted. Check that the game servers use the right LibertyBans database."
  - a GET of the run address changes nothing
- [ ] Run it. Expect FAIL: 404.
- [ ] Implement it like `Admin/Controller/Import.php`: `assertAdminPermission('rebuildCache')`, `assertPostOnly()` on the run action, and a navigation entry under `dataMaintenance`, `display_order="420"`. Its phrase is `admin_navigation.mcnCraftlinkPunishments`: "CraftLink punishments".
- [ ] Refresh the forum. Run the data check, `npx playwright test acp_punishments`, then the whole Playwright and PHPUnit suites. Expect PASS.
- [ ] Commit: `Add-on: read all punishments again from the ACP`

---

## Task 8: Plugin: records and the forum client

**Files (package paths under `plugin/core/src/main/java/com/minecraftcitiesnetwork/craftlink/`):**
- Create in `punishment/`: `PunishmentType`, `PunishmentRecord`, `HistoryCursor`, `OpenPunishment`
- Create in `forum/`: `PunishmentLease`, `OpenPunishmentPage`, `PunishmentBatch`, `PunishmentReply`, `PunishmentResult`
- Modify: `forum/ForumApi.java`, `forum/HttpForumApi.java`, `forum/ForumJson.java`, `forum/Handshake.java`
- Test: `forum/HttpForumApiTest.java`, `forum/ForumJsonTest.java`, `FakeForumApi.java`, and `poll/PollerTest.java` for the new `Handshake` component

**Interfaces:**
```java
public enum PunishmentType { BAN, MUTE, WARN, KICK, DEPORTATION; public @NotNull String wireName(); }

/** playerOnly: given to exactly this player, not to an address as well; never sent to the forum.
    Null: name, staff, staffName and the lifted details when not known; endsAt when permanent. */
public record PunishmentRecord(long id, @NotNull PunishmentType type, @NotNull UUID player, @Nullable String name,
                               @NotNull String reason, @Nullable UUID staff, @Nullable String staffName,
                               @NotNull Instant startedAt, @Nullable Instant endsAt, boolean lifted,
                               @Nullable Instant liftedAt, @Nullable UUID liftedBy, @Nullable String liftedByName,
                               boolean playerOnly) {
    public @NotNull PunishmentRecord asLifted(@Nullable Instant at, @Nullable UUID by, @Nullable String byName);
    public @NotNull PunishmentRecord asDeportation(@NotNull String reason, @Nullable Instant endsAt);
    /** Fills in names that aren't set yet. */
    public @NotNull PunishmentRecord withNames(@NotNull Map<UUID, String> names);
    /** Neither lifted nor past its end, and not a kick. */
    public boolean open(@NotNull Instant now);
}
public record HistoryCursor(@NotNull Instant startedAt, long id) { }
public record OpenPunishment(long id, @NotNull PunishmentType type, @NotNull String reason, @Nullable Instant endsAt) { }

public sealed interface PunishmentLease {
    record Unsupported() implements PunishmentLease { }                                  // an older forum
    record Refused() implements PunishmentLease { }
    record Granted(@Nullable HistoryCursor cursor, boolean fullRead) implements PunishmentLease { }
}
public record OpenPunishmentPage(@NotNull List<OpenPunishment> punishments, boolean more) { }
public record PunishmentBatch(@NotNull List<PunishmentRecord> punishments, @NotNull List<Long> removed,
                              @Nullable HistoryCursor cursor, boolean historyEnd) { }
public sealed interface PunishmentReply {
    record LeaseNotHeld() implements PunishmentReply { }
    record Results(@NotNull List<PunishmentResult> results) implements PunishmentReply { }
}
public sealed interface PunishmentResult {
    record Stored() implements PunishmentResult { }
    record StoreFailed() implements PunishmentResult { }
    record Refused(@NotNull String code) implements PunishmentResult { }
}
// ForumApi
@NotNull PunishmentLease leasePunishments(@NotNull String source, @NotNull UUID instance, @NotNull Set<String> labels);
@NotNull OpenPunishmentPage openPunishments(@NotNull String source, long after);
@NotNull PunishmentReply reportPunishments(@NotNull String source, @NotNull UUID instance, @NotNull PunishmentBatch batch);
// Handshake gains a last component: boolean punishments
```

- [ ] Write the tests in `HttpForumApiTest`, using its `server`, `api` and `respond` helpers. A private `connect()` responds with the handshake sample and calls `handshake()`, as the batch tests do.

```java
@Test
void aLeaseSendsTheContractBodyAndReadsTheCursor() {
    connect();
    this.server.respond(200, ContractSamples.read("punishments-lease.response.json"));

    PunishmentLease lease = this.api.leasePunishments("libertybans", INSTANCE, Set.of("deportation"));

    Assertions.assertEquals(new PunishmentLease.Granted(new HistoryCursor(Instant.ofEpochSecond(1798761600), 41), false), lease);
    Assertions.assertEquals("api/craftlink/punishments/lease", this.server.lastRequest().route());
    Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("punishments-lease.request.json")),
            JsonParser.parseString(this.server.lastRequest().body()));
}

@Test
void aForumWithoutPunishmentsIsNeverAskedForALease() {
    this.server.respond(200, "{\"api_version\": 1, \"server_name\": \"Survival\", \"features\": [\"batch\"]}");
    this.api.handshake();

    Assertions.assertEquals(new PunishmentLease.Unsupported(), this.api.leasePunishments("libertybans", INSTANCE, Set.of()));
    Assertions.assertEquals("api/craftlink/handshake", this.server.onlyRequest().route());
}

@Test
void losingTheLeaseIsAnAnswerNotAFailure() {
    connect();
    this.server.respond(409, ContractSamples.read("punishments-batch.lease-not-held.response.json"));

    Assertions.assertEquals(new PunishmentReply.LeaseNotHeld(), this.api.reportPunishments("libertybans", INSTANCE,
            new PunishmentBatch(List.of(), List.of(), new HistoryCursor(Instant.EPOCH, 1), false)));
}
```
  Also test: the first and refused lease samples; the batch request sample, built from two records and compared as JSON; its response as `[Stored, Refused("craftlink_invalid_punishment")]`; `craftlink_report_failed` as `StoreFailed`; a reply with the wrong number of results as `BAD_RESPONSE`; the open sample; and the open request's route, `api/craftlink/punishments/open&source=libertybans&after=41`.
- [ ] Run `./gradlew :core:test --tests "*HttpForumApiTest"`. Expect FAIL: the types don't compile.
- [ ] Implement. The 409 goes through `Reply.expectedError(409, "craftlink_lease_not_held")`, as `requestLinkCode` does with its own 409. If `FakeForumServer` has no `lastRequest()`, add it beside `onlyRequest()`.
- [ ] `FakeForumApi` gains, for Task 9: `Supplier<PunishmentLease> lease` (default `Granted(null, true)`), `Supplier<PunishmentReply> punishmentReply` (null means everything is stored), `List<PunishmentBatch> punishmentBatches`, `List<OpenPunishment> open`, `int openCalls`, `List<Set<String>> leaseLabels`. Like the forum, it answers `openPunishments` with `open` plus every punishment it has stored that is still open.
- [ ] Run the plugin suite. Expect PASS.
- [ ] Commit: `Plugin: forum client for punishments`

---

## Task 9: Plugin: sync history and events

**Files:**
- Create in `core/.../punishment/`: `PunishmentSource`, `PunishmentLabeller`, `HistoryPage`, `PunishmentRegistry`, `PunishmentSync`, `PunishmentSyncStatus`
- Create in `core/src/test/.../punishment/`: `FakePunishmentSource`, `PunishmentSyncTest`, `PunishmentRegistryTest`
- Modify: `poll/Poller.java`, `poll/PollerTest.java`, `CraftLinkPlugin.java` (the follow-up lambdas only)

**Interfaces:**
```java
/** Where punishments come from. Called on the CraftLink thread; each call waits at most 10 seconds, then throws Unavailable. */
public interface PunishmentSource {
    @NotNull String id();
    /** The next page after the cursor, oldest first by start and then ID, without the cursor's own punishment. */
    @NotNull HistoryPage historyAfter(@Nullable HistoryCursor cursor, int limit);
    @NotNull List<PunishmentRecord> active();
    /** Those of these IDs still in history. */
    @NotNull Map<Long, PunishmentRecord> find(@NotNull Collection<Long> ids);
    /** The player's latest mutes from history, newest first. */
    @NotNull List<PunishmentRecord> recentMutes(@NotNull UUID player, int limit);
    /** Names known now or soon; a slow or unknown one is left out. Never throws Unavailable. */
    @NotNull Map<UUID, String> names(@NotNull Set<UUID> players);
    final class Unavailable extends Outage { public Unavailable(@NotNull String message, @NotNull Throwable cause); }
}
/** @param last the last punishment read, sendable or not; null when nothing was read.  @param end whether history has no more */
public record HistoryPage(@NotNull List<PunishmentRecord> records, @Nullable HistoryCursor last, boolean end) { }

public interface PunishmentLabeller {
    @NotNull String label();
    /** The punishment as it should be shown, or itself when it isn't one of these.
        @param active on an active list read in this same cycle; an older list doesn't count */
    @NotNull PunishmentRecord label(@NotNull PunishmentRecord record, boolean active);
}

/** Thread-safe. Modules add what they offer, and report events; the sync empties the events each cycle. */
public final class PunishmentRegistry {
    public void source(@Nullable PunishmentSource source);        // null removes it
    public void labeller(@Nullable PunishmentLabeller labeller);
    public void changed(@NotNull PunishmentRecord record);        // a later report of the same ID replaces the earlier
    public void deported(@NotNull UUID player);
    public void released(@NotNull UUID player, @NotNull UUID by, @NotNull Instant at);
    public boolean labellerWithoutSource();
}

public final class PunishmentSync {
    public PunishmentSync(@NotNull ForumApi forum, @NotNull PunishmentRegistry registry, @NotNull UUID instance,
                          @NotNull Clock clock, @NotNull Logger logger);
    /** @return whether more is waiting, so the next cycle can start soon */
    public boolean run(@NotNull BooleanSupplier stopping);
    /** New settings are in force: forgets what the forum said. On the CraftLink thread, between cycles. */
    public void forget();
    public @NotNull PunishmentSyncStatus status();                // from any thread
}
public record PunishmentSyncStatus(@NotNull State state, @Nullable Instant lastSync, boolean removalsHeld) {
    public enum State { NO_SOURCE, WAITING, UNSUPPORTED, OTHER_SERVER, SYNCING, STOPPED }
}
// Poller.FollowUp changes from void to:
/** @return whether more work is waiting, so the next cycle can start soon */
boolean run(@NotNull BooleanSupplier stopping);
```

`FakePunishmentSource` holds `List<PunishmentRecord> history` (kept in order), `Set<Long> activeIds`, `Map<UUID, String> names`, a `@Nullable RuntimeException failure` that every call throws, and `Set<Long> hidden`, whose IDs are read but left out of `records`, like address-only punishments. It has a static `ban(long id)` that starts at `NOW - 1000 s + id`.

- [ ] Write `PollerTest` cases: a follow-up returning `true` makes the next delay `BATCH_PAUSE_SECONDS`; one returning `false` leaves it at the poll interval; one that returns `true` doesn't shorten a backoff.
- [ ] Write `PunishmentSyncTest` for this task. Its helper `cycle()` first sets the fake's lease as the forum would: the cursor is the last one sent, and `fullRead` is true until a batch had `historyEnd`.

```java
@Test
void aFirstSyncSendsAllHistoryOldestFirstAndEndsTheRead() {
    this.source.addActive(IntStream.rangeClosed(1, 120).mapToObj(FakePunishmentSource::ban).toList());

    Assertions.assertTrue(cycle());
    Assertions.assertTrue(cycle());
    Assertions.assertFalse(cycle());

    Assertions.assertEquals(List.of(50, 50, 20), this.forum.punishmentBatches.stream().map(b -> b.punishments().size()).toList());
    Assertions.assertEquals(LongStream.rangeClosed(1, 120).boxed().toList(), sentIds());
    Assertions.assertEquals(List.of(false, false, true), this.forum.punishmentBatches.stream().map(PunishmentBatch::historyEnd).toList());
}

@Test
void punishmentsInTheSameSecondAreAllSent() {
    this.source.addActive(LongStream.rangeClosed(1, 120).mapToObj(id -> banAt(id, NOW)).toList());
    cycle();
    cycle();
    cycle();
    Assertions.assertEquals(LongStream.rangeClosed(1, 120).boxed().toList(), sentIds());
}

@Test
void aPageWithNothingToSendStillMovesTheCursor() {
    this.source.addHidden(LongStream.rangeClosed(1, 50).mapToObj(FakePunishmentSource::ban).toList());
    this.source.addActive(List.of(FakePunishmentSource.ban(51)));

    cycle();
    cycle();

    Assertions.assertEquals(50, this.forum.punishmentBatches.getFirst().cursor().id());
    Assertions.assertEquals(List.of(51L), sentIds());
}

@Test
void losingTheLeasePartWayDoesNotFailTheCycle() {
    this.source.addActive(List.of(FakePunishmentSource.ban(1)));
    this.forum.punishmentReply = PunishmentReply.LeaseNotHeld::new;

    Assertions.assertDoesNotThrow(() -> this.sync.run(() -> false));
    Assertions.assertEquals(PunishmentSyncStatus.State.OTHER_SERVER, this.sync.status().state());
}

@Test
void aModuleErrorStopsTheSourceAndIsLoggedOnce() {
    this.source.failure = new IllegalStateException("bug");
    this.sync.run(() -> false);
    this.sync.run(() -> false);
    Assertions.assertEquals(1, this.log.count(Level.SEVERE));
    Assertions.assertEquals(PunishmentSyncStatus.State.STOPPED, this.sync.status().state());
}
```
  And one test for each of these:
  - a punishment that isn't active, a kick or past its end is sent as lifted, and a kick and an expired one are not
  - one that started less than a minute before the active list was read, or after it, isn't sent as lifted: start dates are whole seconds from another server's clock
  - one that ends less than a minute from now isn't sent as lifted, so one that simply ran out shows as expired
  - a ban and its pardon that both arrive before one cycle are only ever sent as lifted
  - a cursor the forum has reset to null in mid-lease is followed in the next cycle
  - caught up, with no full read running, nothing is sent
  - an event from a server without the lease is sent without `cursor`, `historyEnd` or `removed`
  - a pardon event is sent with `liftedByName`, also from a server without the lease; when the name can't be found, the record waits up to three tries before it is sent without one
  - `deported` sends the newest mute that the labeller recognises only if it is on an active list read in that cycle; a player whose only such mute has ended sends nothing
  - `released` picks the newest such mute that started at or before `at`, and sends it as lifted then by that person; an undeport and a new deportation before one cycle lift only the first
  - an ordinary mute followed by a deportation before one cycle gives one mute and one deportation
  - a label is sent with the lease, and records are labelled before they are sent
  - names are asked for only for the records being sent
  - `StoreFailed` is sent again and dropped after three tries, with one warning; `Refused` is dropped at once, with a warning naming the ID and the code
  - `Unavailable` and `ForumException` are thrown, and events taken before them are kept
  - after `Unavailable`, no lease is asked for while the source is down, so another server can take over; it is asked for again once `active()` answers
  - while the outbox holds a failed punishment, `historyEnd` isn't sent; it goes out alone afterwards
  - an `Unsupported` forum: one info line in total, and nothing else is sent
  - `stopping` before the first request sends nothing
  - without a source, nothing is sent and the state is `NO_SOURCE`
- [ ] Run `./gradlew :core:test --tests "*PunishmentSyncTest"`. Expect FAIL: the types don't compile.
- [ ] Implement `Poller`: `cycle()` returns whether jobs *or* a follow-up have more waiting. In `CraftLinkPlugin` the two existing follow-ups become lambdas that return `false`.
- [ ] Implement `PunishmentSync.run`, in this order, checking `stopping` before each request:
  1. No source, or a source that has stopped: discard the registry's events, set the state and return false.
  2. If the last run met `Unavailable`, read the active list now. While that fails, throw it again without asking for the lease.
  3. Empty the registry's events into the **outbox**, a `LinkedHashMap<Long, PunishmentRecord>` of what waits to be sent. For `deported` and `released`, look through `recentMutes(player, 10)`. A `deported` event also reads the active list.
  4. Ask for the lease. Without it, forget everything only a holder keeps, send up to 50 from the outbox, and return whether more is left. If the forum is too old, clear the outbox.
  5. With it: send up to 50 from the outbox.
  6. Read the active list if it is older than a minute, then one history page after the lease's cursor, and send the page with the new cursor. Send `historyEnd` only while `fullRead` is true and the outbox is empty. Send nothing when the page is empty and no full read is running.
  7. Return whether the outbox isn't empty or the page wasn't the end.

  Rules for all of them:
  - **Lifted.** A history record is lifted when it isn't a kick, isn't on the active list, started a minute or more before that list was read, and ends a minute or more from now. One that an event reported as lifted counts as not active until the list is read again.
  - **Label, then names.** Every record is labelled and given its names just before it is sent, from the outbox as well as from history. `label(record, true)` is only for a record on an active list read in this same cycle. A stale list could turn a staff mute into a deportation for good.
  - **When a forum request throws,** forget the working copy (Task 10), because the forum may have stored what was sent.

  Any `RuntimeException` or `LinkageError` other than `Outage`, `ForumException` and `CancellationException` stops the source: log it at SEVERE once and return false.
- [ ] Run the plugin suite. Expect PASS.
- [ ] Commit: `Plugin: send punishment history and events to the forum`

---

## Task 10: Plugin: the minute check

**Files:** modify `core/.../punishment/PunishmentSync.java` and `PunishmentSyncTest.java`.

**Interfaces:** nothing new. `PunishmentSync.PROTECT_FROM = 20`, `CHECK_EVERY = Duration.ofMinutes(1)`, `REFETCH_EVERY = Duration.ofMinutes(10)`.

- [ ] Write the tests. `caughtUp()` leases with a cursor at the end of history and `fullRead` false; `this.forum.open` is the forum's list.

```java
@Test
void eachDifferenceIsSentOnce() {
    this.source.addActive(List.of(ban(1), withReason(ban(2), "New"), ban(3)));      // 3 isn't on the forum
    this.source.addHistory(List.of(ban(4)));                                        // lifted: in history, not active
    this.forum.open = List.of(open(1, "Griefing"), open(2, "Old"), open(4, "Griefing"), open(5, "Griefing")); // 5 was expunged
    caughtUp();

    this.sync.run(() -> false);

    PunishmentBatch sent = this.forum.punishmentBatches.getLast();
    Assertions.assertEquals(Map.of(2L, false, 3L, false, 4L, true), sent.punishments().stream()
            .collect(Collectors.toMap(PunishmentRecord::id, PunishmentRecord::lifted)));
    Assertions.assertEquals(List.of(5L), sent.removed());

    this.forum.punishmentBatches.clear();
    this.clock.advance(Duration.ofMinutes(1));
    this.sync.run(() -> false);
    Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    Assertions.assertEquals(1, this.forum.openCalls);
}

@Test
void anEmptyDatabaseRemovesNothing() {
    this.forum.open = LongStream.rangeClosed(1, 20).mapToObj(id -> open(id, "Griefing")).toList();
    caughtUp();

    this.sync.run(() -> false);

    Assertions.assertEquals(List.of(), this.forum.punishmentBatches);
    Assertions.assertTrue(this.sync.status().removalsHeld());
    Assertions.assertEquals(1, this.log.count(Level.WARNING));
}
```
  `withReason(record, reason)` is a static helper of the test class. And one test for each of these:
  - 19 of 19 gone: all 19 are removed; 20 of 40 gone: all 20 are removed; 21 of 40 gone: none are
  - an end date differing by less than a second isn't a change
  - a forum deportation that this server only knows as a mute is compared by end date alone, so nothing is resent each minute
  - an open punishment whose end has passed is dropped from the working copy without a request
  - 120 changes are sent 50, 50 and 20 over three cycles, and `run` returns true until the last
  - the check doesn't run while a full history page keeps coming, or within a minute of the last
  - a refused punishment isn't sent again by the next check
  - one that always gets `StoreFailed` is sent three times, not again by the next check, again after the open list is next fetched, and logs one warning in all
  - a ban made after the last list was read, and sent from history in the cycle of a check, isn't sent as lifted
  - an open punishment ending less than a minute from now isn't sent as lifted
  - a forum mute that is now labelled a deportation is a change
  - a row that appears on the forum later, and isn't in history, is removed after 10 minutes
  - a batch that throws makes the next check fetch the open list again
  - once removals are held, the next check makes one `find` call, not one per 50 missing
  - after losing and regaining the lease, the open list is fetched again; an open list of two pages is fetched with `after` as the first page's last ID
  - the held warning is logged once, and `removalsHeld` clears when a check finds the punishments again
- [ ] Run `./gradlew :core:test --tests "*PunishmentSyncTest"`. Expect FAIL: no check is made.
- [ ] Implement it as a step between 6 and 7 of `run`, when the history page was the end and a minute has passed. It always reads the active list itself, after the history page, and that list replaces the older one. The forum's open list is fetched again when the copy is 10 minutes old, because a server without the lease may have added something. The type, reason and end date are compared after labelling. Differences go to the outbox and to a queue of removals. One request carries up to 50 punishments and up to 50 removals, and the working copy changes only when the forum answers `Stored`. Missing IDs go to `find` 50 at a time, checking `stopping` between calls. While removals are held and 20 or more, and over half, are still missing, look up only the first 50, and stay held if none are found. The IDs of refused punishments are kept until a restart.
- [ ] Run the plugin suite. Expect PASS.
- [ ] Commit: `Plugin: compare active punishments with the forum each minute`

---

## Task 11: Plugin: the module system and status lines

**Files:**
- Create: `plugin/buildSrc/src/main/kotlin/craftlink-module.gradle.kts`
- Modify: `CraftLinkPlugin.java`, `command/CraftLinkCommand.java`, `command/StatusReplies.java`, `message/MessageKeys.java`, `messages.yml`, `paper-plugin.yml`, `platform/paper-plugin/build.gradle.kts`, `gradle/libs.versions.toml`
- Test: `StatusRepliesTest`, `PluginDescriptorTest`

**Interfaces:**
- `CraftLinkPlugin.punishments()` returns the `PunishmentRegistry`. It is created as a field, so it exists before any module starts.
- `StatusReplies.lines(ConnectionStatus, boolean sharedKey, PunishmentSyncStatus punishments, String forumUrl)`

- [ ] Write the `StatusRepliesTest` cases below, and update its existing calls to pass `NO_SOURCE`, which adds no line:

| State | Key | Text |
|---|---|---|
| `SYNCING` | `status.punishments-syncing` | `<gray>Punishments: this server is syncing them. Last sync: <white><time></white>.` |
| `OTHER_SERVER` | `status.punishments-other-server` | `<gray>Punishments: another server is syncing them.` |
| `UNSUPPORTED` | `status.punishments-unsupported` | `<yellow>Punishments aren''t sent: update the add-on on the forum, then run <white>/craftlink reload</white>.` |
| `STOPPED` | `status.punishments-stopped` | `<red>Punishments stopped after an error. See the console, then restart the server.` |
| `WAITING` | `status.punishments-waiting` | `<gray>Punishments: not synced yet.` |
| `removalsHeld` | `status.punishments-removals-held` | `<red>Most punishments are missing from LibertyBans, so none were removed from the forum. Check its database settings.` |

  Like the held-up line, they show only while the forum answers.
- [ ] Write the `PluginDescriptorTest` case: parse the YAML and assert that `dependencies.server.LibertyBans` and `.Deportation` each have `load: BEFORE`, `required: false` and `join-classpath: true`.
- [ ] Run `./gradlew :platform:paper-plugin:test`. Expect FAIL. `MessageKeysTest` also fails until both the keys and the lines exist.
- [ ] Implement the messages and the descriptor, then wire `CraftLinkPlugin`:
  - One `UUID instance`, shared by `StatusReporter` and `PunishmentSync`.
  - Follow-ups in the order groups, punishments, status. `forget()` on reload, beside `status.forget()`.
  - `startModules()` right before `loop.start()`, as in the playbook, catching `IOException | LinkageError`. After it, warn when `punishments().labellerWithoutSource()`: "The Deportation module needs the LibertyBans module, so deportations aren't sent to the forum."
  - `onDisable` calls `modules.stop()` **after** `threads.stop(...)`, with a comment saying why.
- [ ] Add the module convention:

```kotlin
// A feature module: a jar of its own in plugins/CraftLink/modules/, loaded under CraftLink's class loader.
plugins {
    `java-library`
    id("craftlink-conventions")
    id("com.gradleup.shadow")
    id("craftlink-shared-relocation")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

base {
    archivesName = "craftlink-${project.name}"
}

dependencies {
    compileOnly(project(":platform:paper-plugin"))
    compileOnly(libs.findLibrary("plugin-infrastructure").get())
    testImplementation(project(":platform:paper-plugin"))
    testImplementation(libs.findLibrary("paper-api").get())
}

tasks {
    build { dependsOn("shadowJar") }
    jar { archiveClassifier = "unshaded" }
    named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") { archiveClassifier = "" }
}

// The plugin project uses this to put the module jars in the test server's folder.
val moduleJar: Configuration by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts { add(moduleJar.name, tasks.named("shadowJar")) }
```
- [ ] Add to the catalog: `libertybans = "1.2.0-M1"`, `deportation = "2.2.2"`, `libertybans-api = org.libertybans:bans-api` and `deportation-api = com.minecraftcitiesnetwork:deportation-api`. Both can be downloaded from repositories the build already uses.
- [ ] Run the plugin suite. Expect PASS.
- [ ] By hand, since the lifecycle needs a server: `./gradlew runServer` without any module. CraftLink enables, `/craftlink status` has no punishment line, and stopping is clean.
- [ ] Commit: `Plugin: load feature modules and show the punishment sync's status`

---

## Task 12: The LibertyBans module

**Files:**
- Create in `plugin/modules/libertybans/`: `build.gradle.kts`, `src/main/resources/module-manifest.yml`, and in package `com.minecraftcitiesnetwork.craftlink.libertybans`: `LibertyBansModule`, `LibertyBansBinding`, `LibertyBansSource`, `LibertyBansRecords`; tests `LibertyBansRecordsTest`, `FakePunishment`
- Modify: `plugin/settings.gradle.kts` (`include("modules:libertybans")`), `platform/paper-plugin/build.gradle.kts` (the `Sync` task)

**Interfaces:**
```java
final class LibertyBansRecords {
    /** Empty for a punishment on an address alone. Never holds an address. */
    static @NotNull Optional<PunishmentRecord> toRecord(@NotNull Punishment punishment);
}
final class LibertyBansBinding {   // the only class the entry class touches; it names LibertyBans types
    static @NotNull Runnable connect(@NotNull PunishmentRegistry registry);   // the result disconnects
}
```

`build.gradle.kts` applies `craftlink-module` and has `compileOnly(libs.libertybans.api)` and `testImplementation(libs.libertybans.api)`. The manifest:

```yaml
module-name: libertybans
entry-class: com.minecraftcitiesnetwork.craftlink.libertybans.LibertyBansModule
author: MinecraftCitiesNetwork
expected-plugin-class: com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin
reloadable: false
```

- [ ] Write `LibertyBansRecordsTest`, with `FakePunishment` a hand-written `Punishment`:

```java
@Test
void anAddressNeverReachesARecord() {
    NetworkAddress address = NetworkAddress.of(new byte[] {(byte) 203, 0, 113, 7});

    Assertions.assertEquals(Optional.empty(), LibertyBansRecords.toRecord(punishment(AddressVictim.of(address))));
    Assertions.assertEquals(Optional.empty(), LibertyBansRecords.toRecord(
            punishment(CompositeVictim.of(CompositeVictim.WILDCARD_UUID, address))));
    PunishmentRecord both = LibertyBansRecords.toRecord(punishment(CompositeVictim.of(NOTCH, address))).orElseThrow();
    Assertions.assertEquals(NOTCH, both.player());
    Assertions.assertFalse(both.toString().contains("203"));
}
```
  Also: `playerOnly` is true for a player and false for a player and address; each of the four types; a permanent one has a null `endsAt`; a console operator has a null `staff` and the name `Console`; a player operator has the UUID and a null name; `lifted` is always false, because the sync decides it.
- [ ] Run `./gradlew :modules:libertybans:test`. Expect FAIL: no such class.
- [ ] Implement `LibertyBansRecords`, then `LibertyBansSource`:

| Method | LibertyBans call |
|---|---|
| `historyAfter` | `selectionBuilder().selectAll().limitToRetrieve(limit + 1)`, with `seekAfter(cursor.startedAt(), cursor.id())` only when there is a cursor, then `getAllSpecificPunishments(SortPunishments.OLDEST_FIRST)`. Drop the cursor's own ID, then keep `limit`. |
| `active` | `selectActiveOnly()`, `getAllSpecificPunishments(OLDEST_FIRST)` |
| `find` | `getHistoricalPunishmentById(id)` for each, all started before waiting |
| `recentMutes` | `selectAll().victim(PlayerVictim.of(player)).type(MUTE).limitToRetrieve(limit)`, `NEWEST_FIRST` |
| `names` | `getUserResolver().lookupName(uuid)` for each, waiting 2 seconds in total and leaving out what isn't there |

  - **Always pass the order.** The call without one is newest first, and with a limit that silently skips history.
  - A page has reached the end when it was read with fewer than `limit` after dropping the cursor's own.
  - Waits use `toCompletableFuture().get(10, SECONDS)`. A timeout or a failed future becomes `PunishmentSource.Unavailable("LibertyBans took over 10 seconds to answer")` or `("LibertyBans couldn't read its database")`. An interrupt becomes `Stopping.interrupted(ex)`. A `RejectedExecutionException` from the call itself is also `Unavailable`: that is what `/libertybans restart` causes. In `names` it only leaves the names out.
- [ ] Implement `LibertyBansBinding`: find LibertyBans with `OmnibusProvider.getOmnibus().getRegistry().getProvider(LibertyBans.class)`; when it isn't there, throw `IllegalStateException`. Register the listeners for `PostPunishEvent` and `PostPardonEvent` at `ListenerPriorities.NORMAL`; the pardon sends `asLifted(now, operator's UUID, null)`, or `asLifted(now, null, "Console")` for the console. Set the source last. Disconnecting removes the listeners, then the source.
- [ ] Implement `LibertyBansModule` as the playbook's `MailNotifyModule`: `isPluginEnabled("LibertyBans")`, else one info line; `catch (LinkageError)`, logged at SEVERE.
- [ ] Add `installModules`, a `Sync` task in the paper-plugin build that copies the module jars into `run/plugins/CraftLink/modules/` and preserves everything that isn't a jar. `runServer` depends on it.
- [ ] Check the jar: `javap -v` on `LibertyBansModule` names its superclass under `com.minecraftcitiesnetwork.craftlink.libraries.`, and `jar tf` shows no LibertyBans, Paper or plugin-infrastructure classes.
- [ ] Run the plugin suite. Expect PASS.
- [ ] By hand, with LibertyBans 1.2.0-M1 and the test forum: ban, unban, mute, warn, kick, and a ban on an IP address alone. Each shows on the forum after one poll with the right names, and the address never appears in the forum's table. Then run without LibertyBans: one info line, no error. The person running the server accepts the Minecraft EULA.
- [ ] Commit: `LibertyBans module`

---

## Task 13: The Deportation module

**Files:**
- Create in `plugin/modules/deportation/`: `build.gradle.kts`, `src/main/resources/module-manifest.yml`, and in package `com.minecraftcitiesnetwork.craftlink.deportation`: `DeportationModule`, `DeportationBinding`, `DeportationLabeller`, `DeportationReason`; tests `DeportationReasonTest`, `DeportationLabellerTest`
- Modify: `plugin/settings.gradle.kts`

**Interfaces:**
```java
// build.gradle.kts: plugins { id("craftlink-module") }, with
//   compileOnly(libs.deportation.api) and testImplementation(libs.deportation.api)
// module-manifest.yml: module-name: deportation
//   entry-class: com.minecraftcitiesnetwork.craftlink.deportation.DeportationModule
//   author: MinecraftCitiesNetwork, reloadable: false
//   expected-plugin-class: com.minecraftcitiesnetwork.craftlink.paper.CraftLinkPlugin
final class DeportationReason {
    /** What staff typed, from a deportation mute's reason; empty when it isn't one. */
    static @NotNull Optional<String> parse(@NotNull String muteReason);
}
final class DeportationLabeller implements PunishmentLabeller {
    DeportationLabeller(@NotNull DeportationApi deportations);   // label() is "deportation"
}
```

- [ ] Write `DeportationReasonTest`:

```java
@ParameterizedTest
@CsvSource(delimiter = '|', value = {
        "Deportation: Alt account (Expiry: None)|Alt account",
        "Deportation: Alt account (Expiry: 2027-01-03 12:00:00 UTC)|Alt account",
        "Deportation: Alt (main: Bob) (Expiry: None)|Alt (main: Bob)",
        "Deportation: Alt account (Expiry: None) - Completed 2026-12-30 09:15:00 UTC|Alt account",
        "Deportation: reworded by staff|reworded by staff",
})
void theTextDeportationAddedIsRemoved(String muteReason, String typed) {
    Assertions.assertEquals(Optional.of(typed), DeportationReason.parse(muteReason));
}

@Test
void otherMutesAreNotDeportations() {
    Assertions.assertEquals(Optional.empty(), DeportationReason.parse("Spam"));
    Assertions.assertEquals(Optional.empty(), DeportationReason.parse("See Deportation: rules"));
}
```
  `DeportationLabellerTest`, with `DeportationApi` as a small fake:
  - a mute with the wording that isn't active keeps its own reason and end date, also when the player is deported again now
  - an active one takes both from Deportation, or keeps its own when Deportation has none
  - an active mute on the player and their address, without the wording, stays a mute: staff gave it, and Deportation leaves it alone
  - an *active* mute with other wording, on a player who is deported now, takes the reason and `releaseAt` from Deportation
  - the same mute when not active stays a mute
  - a ban with the wording stays a ban
- [ ] Run `./gradlew :modules:deportation:test`. Expect FAIL: no such classes.
- [ ] Implement them. `parse` matches `^Deportation: (.*) \(Expiry: [^()]*\)(?: - Completed .*)?$` with `DOTALL`, and otherwise only drops the prefix.
- [ ] Implement `DeportationBinding`: `DeportationApi` from Bukkit's `ServicesManager`; `PlayerDeportedEvent` calls `registry.deported(player)`; `PlayerUndeportedEvent` calls `registry.released(player, operator, now)` only when `operator()` isn't null. The labeller is set last. This module names no LibertyBans type: the mute is found through `PunishmentSource.recentMutes`.
- [ ] Run the plugin suite. Expect PASS. Repeat Task 12's jar check.
- [ ] By hand, with Deportation 2.2.2: deport, change the reason, undeport; each shows once, as a deportation, with who released the player. Then run with this module but without the LibertyBans module: one warning, no error.
- [ ] Commit: `Deportation module`

---

## Task 14: Documentation, CI and the whole thing together

**Files:** `README.md`, `CLAUDE.md`, `.github/workflows/ci.yml`

- [ ] `README.md`:
  - a **Punishments** section: which jar goes where, the same modules on every server, one LibertyBans database per forum, updating the forum first
  - the three permissions, how to make the portal public, and how to hide the notice from a group
  - the privacy notes: addresses are never sent, and reasons show as staff typed them
  - **Read all punishments again**
  - when updating the forum after the servers, run `/craftlink reload` on each
  - when updating, delete the old module jars first; "Duplicate module name" in the log means one is still there
  - end a deportation with `/undeport`: after a LibertyBans `/unmute`, the forum shows it as lifted although the player is still deported
- [ ] `CLAUDE.md`: the `modules/` projects, the new spec files, the four release files, and that modules stop after the sync threads.
- [ ] CI: `./gradlew build` already builds and tests the modules. After it, add a step that fails unless `plugin/platform/paper-plugin/build/libs/craftlink-paper-*.jar`, `plugin/modules/libertybans/build/libs/craftlink-libertybans-*.jar` and `plugin/modules/deportation/build/libs/craftlink-deportation-*.jar` exist, leaving out `-unshaded`.
- [ ] **Upgrade check.** The forum's add-on folder is a link into this repo, so never install a zip through it: that would overwrite the new code. Point the link at a checkout of the old release instead. `L` is `$DF/www/src/addons/MinecraftCitiesNetwork/craftlink`, `R` the repo, `T` an empty temporary folder. All work must be committed first.

```sh
git -C "$R" worktree add "$T/old" 0.1.5
cd "$DF/www" && php cmd.php xf-addon:uninstall MinecraftCitiesNetwork/craftlink -n
rm "$L" && ln -s "$T/old/xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink" "$L"
php cmd.php xf-addon:install MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs
# In the ACP: create the user cl_oldmod and appoint it as a moderator with "View warnings". Delete it after the check.
rm "$L" && ln -s ../../../../addons/craftlink/xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink "$L"
php cmd.php xf-addon:upgrade MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs
git -C "$R" worktree remove "$T/old"
```
  `rm "$L"` has no trailing slash, so it removes the link and not the repo's files. Expect: `cl_oldmod` opens `punishments/` at once, and `npx playwright test install` passes.
- [ ] **Clean install check.** Extend `uninstall_check.sh` with `xf_navigation` rows like `mcnCraftlink%` and `xf_permission_interface_group` rows like `mcnCraftlink%`. Then:

```sh
cd "$DF/www" && php cmd.php xf-addon:uninstall MinecraftCitiesNetwork/craftlink -n && zsh "$R/xenforo/dev/e2e/uninstall_check.sh"
rm "$L" && unzip -q "$R/xenforo/dist/craftlink-0.2.0.zip" 'upload/*' -d "$T/zip" && cp -R "$T/zip/upload/" "$DF/www/"
php cmd.php xf-addon:install MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs
# PHPUnit and Playwright, both whole
php cmd.php xf-addon:uninstall MinecraftCitiesNetwork/craftlink -n && zsh "$R/xenforo/dev/e2e/uninstall_check.sh"
test ! -L "$L" && rm -r "$L"
ln -s ../../../../addons/craftlink/xenforo/upload/src/addons/MinecraftCitiesNetwork/craftlink "$L"
php cmd.php xf-addon:install MinecraftCitiesNetwork/craftlink -n && php cmd.php xf:run-jobs && zsh "$R/xenforo/dev/e2e/reset.sh"
```
- [ ] **Two servers, by hand**, on one LibertyBans 1.2.0-M1 database with Deportation, against the test forum:

| Do | Expect |
|---|---|
| Start with more than 51 existing punishments | The forum's count equals LibertyBans' `countNumberOfPunishments()`, less those on addresses alone |
| `/craftlink status` on both | One says it is syncing, the other that another server is |
| Ban on the server that isn't syncing | On the forum after one poll |
| Change a ban's reason; expunge a ban | Changed, and gone, within about a minute |
| Deport, then undeport | One deportation, never a mute as well; the notice comes and goes beside posts |
| Stop the syncing server | The other takes over within about 90 seconds |
| With 20 or more open punishments on the forum, stop one server and point the other at an empty LibertyBans database. Wait until its status says it is syncing. Point it back afterwards. | Nothing is removed, and the status line says so |

- [ ] Run every suite a last time, `python3 contract/check.py` and `zsh scripts/scrub-check.sh`. Record the counts beside the baseline, and list anything that wasn't run.
- [ ] Commit: `Docs and CI for the punishments portal`

Releasing 0.2.0 isn't part of this plan. It needs its own go-ahead.
