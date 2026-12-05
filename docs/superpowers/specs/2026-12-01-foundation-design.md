# CraftLink foundation: API, account linking and link import

**Status:** approved design, 2026-12-01
**Piece 1 of 5.** The others are: 2 group sync, 3 register via server, 4 player display (Minecraft name and head), 5 server status. Each one gets its own spec.

## Goal

A player can link their Minecraft account to their forum account, and the two halves of CraftLink can talk to each other in both directions. Forums that ran the old MineSync add-on can bring their existing links across.

When this piece is done:

- A player types `/link` in game, opens the link it gives them, confirms on the forum, and is linked.
- The server runs the configured on-link commands.
- A member can unlink from their account page, and an admin can link or unlink from the ACP.
- An admin can import every link from the old add-on without losing or corrupting any.

## Background and constraints

- **Written from scratch.** Nothing is copied from the old add-on or plugin: no code, phrases, templates, config text or images. The old add-on's table and column names appear only in the import step.
- **Open source** under GPL-3.0, in one repo: `plugin/` (Paper plugin), `xenforo/` (XenForo add-on) and `contract/` (the API both halves follow). Both halves share one version number and ship in one release.
- **Groups flow one way**, from the game to the forum (piece 2). Communication goes both ways: the forum queues work and the plugin polls for it. Polling was chosen over the forum calling the server, because polling needs no open port or TLS on the game server and works on any host.
- **The live forum switches over only after all five pieces ship.** Until then it keeps running the old add-on and plugin, so no feature disappears and the old group and track data stays in place for piece 2's import.
- **Several game servers, one LuckPerms database.** Any server can do any untargeted job.
- **Targets:** Paper 26.3, Java 25, XenForo 2.3. LuckPerms is required from piece 2, the first piece that uses it.

## Architecture

```
Game server (plugin)                         Forum (add-on)
  /link ───── POST link-codes ────────────▶  stores code, returns URL
                                             player confirms on the forum
                                             link saved, "linked" job queued
  poll ────── POST jobs/claim ────────────▶  returns claimable jobs (60 s lease)
  run job ─── POST jobs/{id}/complete ────▶  job deleted
```

### Identity and authentication

The plugin uses XenForo's own REST API. For each game server, the admin creates a **guest** API key with the `craftlink:server` scope and puts it in that server's config. Every CraftLink endpoint checks that scope. A guest key acts as the guest user, so the endpoints skip XenForo's guest viewing-permission and board-closed checks. Otherwise a private forum, or a board closed for maintenance, would cut every game server off. The endpoints show no forum content, and the scope is their authorisation.

The forum identifies a server by its API key's ID. A server's display name is the key's title. This avoids a separate home-made key system, and revoking a key in the ACP cuts that server off.

### API version 1

All routes sit under `api/craftlink/`. The plugin always calls them as `<forum-url>/index.php?api/craftlink/<path>`, which works on every forum. The `/api/...` form only works where the web server rewrites URLs. Errors use XenForo's standard API error body (`errors[].code`). Each endpoint has sample request and response files in `contract/v1/`.

| Method and path | Request | Response |
|---|---|---|
| `GET handshake` | none | `api_version` (integer, `1`), `addon_version`, `server_name` |
| `POST link-codes` | `uuid`, `name` | `url`, `expires_at`. Error `craftlink_already_linked` (409) with `forum_username` when the UUID is already linked. |
| `POST jobs/claim` | `limit` (1–50, default 20) | `jobs[]`, each with `id`, `type`, `uuid`, `name`, `payload`; plus `lease_seconds` |
| `POST jobs/{id}/complete` | none | `success` |
| `POST jobs/{id}/fail` | `reason` | `success` |

**Version check.** The plugin calls `handshake` on start and on `/craftlink reload`. It works only when `api_version` is exactly the version it was built for. A new API version is only needed when a change breaks the old one. Adding a field to a response is not a breaking change.

### Jobs

A job is a row in the forum's job table. Piece 1 defines two job types:

| Type | Queued when | Who may claim it | What the plugin does |
|---|---|---|---|
| `linked` | A link is made, by a player or an admin | Only the server whose key created the link code. Links an admin makes have no origin server, so any server may claim them. | Runs `on-link.commands` and, if the player is online on that server, sends them the `link.linked` message. Fires `PlayerLinkedEvent`. |
| `unlinked` | A link is removed | Any server | Fires `PlayerUnlinkedEvent`. |

**Claiming.** Claiming sets a lease: `claimed_by` is the key ID, and `claimed_until` is now plus 60 seconds. A job is claimable when it is unclaimed or its lease has run out. Claiming runs as a single conditional update, so two servers can never hold the same job at the same time. Each claim also writes a random `claim_token` and reads back by it, so a claim returns only the jobs it took, even if two servers wrongly share a key and claim in the same second. A server that crashes mid-job loses its lease, and another server picks the job up.

**Finishing.** `complete` deletes the job if the reporting server is still its last claimant, even after the lease ran out. If another server has claimed it since, `complete` returns `craftlink_job_not_held` and the plugin treats that as done. A `complete` that doesn't land (the forum unreachable, a timeout, a 5xx) is kept in memory and sent again at the start of the next cycle, before claiming; a job claimed again meanwhile is reported without running. Any failure other than an unreachable forum or a rejected key keeps it owed with one warning, without stopping the cycle; a later report always ends it, since the forum either deletes the job or says another server holds it. Each cycle re-sends at most 20 owed reports, oldest first. One that fails again goes to the back, and a server error ends the round, since the whole forum may be failing. While 20 or more are owed, the cycle claims no new jobs, `/craftlink status` says job reports aren't getting through, and the console logs it once when it starts and once when it ends; group and status reports still go out. `fail` adds one to `attempts` and releases the lease. After 10 attempts the job is marked failed and written to XenForo's error log. An hourly cron deletes failed jobs older than 30 days and link codes past their expiry.

**Running a job twice.** Job handlers must be safe to run twice, because a lease can run out while a slow server is still working. Piece 1's handlers are safe except for operator commands (see Known limitations).

## Linking flow

1. The player runs `/link`. The plugin sends their UUID and name to `link-codes`.
2. The forum creates a random 32-character code that is valid for the "Link code lifetime" option (default 10 minutes). It replaces any earlier unexpired code for the same UUID.
3. The player gets a clickable message with `/craftlink/link/<code>`.
4. On the forum, at that page:
   - **Logged out:** the forum asks the player to log in, then returns them to the page. Piece 3 adds "or sign up" at this step.
   - **Logged in:** the page shows "Link Minecraft account *Name* to *ForumName*?" with a Link button.
   - **Errors:** an expired or unknown code, this forum account already being linked, or the Minecraft account having been linked elsewhere since the code was made. Each shows its own error message.
5. On confirm, the link is saved, the code is deleted and a `linked` job is queued, all in one transaction.

**Rules:** each Minecraft account has at most one forum account and the reverse, enforced by unique keys in the database. A member needs the "Can link a Minecraft account" permission, which is granted to registered users on install.

**Unlinking:**
- **Members:** from **Account > Minecraft account**, when the "Members can unlink" option is on (default on).
- **Admins:** from the ACP user editor, which can also link manually by UUID and name.
- Every unlink queues an `unlinked` job.

## Data (add-on)

New tables only. Nothing is added to `xf_user`, so uninstalling drops these tables and leaves nothing else behind.

| Table | Columns | Keys |
|---|---|---|
| `xf_mcn_craftlink_link` | `user_id`, `minecraft_uuid` varchar(36) (lower case, with hyphens), `minecraft_name` varchar(17), `link_date` | Primary key `user_id`; unique `minecraft_uuid` |
| `xf_mcn_craftlink_link_code` | `code` varchar(32), `minecraft_uuid`, `minecraft_name`, `api_key_id`, `expiry_date` | Primary key `code`; unique `minecraft_uuid` |
| `xf_mcn_craftlink_job` | `job_id`, `job_type` varchar(50), `minecraft_uuid`, `minecraft_name`, `payload` (JSON), `target_api_key_id` (0 = any server), `claimed_by`, `claimed_until`, `attempts`, `failed` bool, `create_date` | Primary key `job_id`; key (`failed`, `claimed_until`) |

Add-on naming:
- **ID:** `MinecraftCitiesNetwork/craftlink`.
- **Title:** `craftlink`.
- **Class namespace:** `MinecraftCitiesNetwork\craftlink`, in `upload/src/addons/MinecraftCitiesNetwork/craftlink/`.
- **Prefixes:** phrases, options and permissions use `mcn_craftlink_` / `mcnCraftlink`, following the AdvancedFormsEditor pattern (`mcn_afe_`).

The vendor part keeps the case of the other MinecraftCitiesNetwork add-ons because XenForo builds an add-on's ID from its folder names. On a case-insensitive disk, such as the macOS dev machine, a lower-case vendor folder would merge into the existing `MinecraftCitiesNetwork/` folder. The add-on would then get a different ID in development than on a Linux forum.

## Import from the old add-on

The ACP page **Tools > Data maintenance > Import from MineSync** uses XenForo's `import` admin permission. When the `xf_user.ncms_uuid` column doesn't exist, it says there is nothing to import.

- **Reads only.** It never writes to, renames or drops anything belonging to the old add-on.
- **Can run again.** Users who already have a CraftLink link are skipped, so running it twice changes nothing.
- **Runs as a XenForo job** in batches of 500 users, so a large forum doesn't time out. The page shows the last run's report, stored in the data registry under `mcnCraftlinkImport`.
- **Rules per row** (rows where `ncms_uuid` is blank are ignored):

  | Old data | Result |
  |---|---|
  | A valid UUID, with or without hyphens | Imported, lower case with hyphens |
  | Not a valid UUID | Skipped and listed |
  | The same UUID on two or more users | None of them imported; all listed together |
  | The UUID is already linked to a different user in CraftLink | Skipped and listed |
  | `ncms_username` blank | Imported with a blank name. Pages show "Minecraft account" instead, and piece 2 fills the name on the player's next join. A blank name is stored because the name column is too short for a UUID. |

- **Old links don't trigger on-link commands.** Imported links queue no `linked` job, so players are not given rewards a second time.

**Changeover order.** This goes in the README, and on the import page as one short line.
1. Install CraftLink.
2. *Disable* the old add-on, which keeps its data.
3. Run the import and fix any listed rows.
4. Replace the old plugin with CraftLink on every game server.
5. Check that linking works.
6. **Don't uninstall the old add-on** until you're happy with the import, which copies links and group and track mappings together. Uninstalling deletes all its data.

The import is tied to the old add-on's final version, 4.0.9. Group and track mappings are imported in piece 2.

## Plugin

Multi-module, following the playbook (`project-setup`), with group ID `com.minecraftcitiesnetwork`:

| Module | Holds | Depends on Paper? |
|---|---|---|
| `api` | `PlayerLinkedEvent` and `PlayerUnlinkedEvent` (player UUID, Minecraft name, forum user ID, forum username) | Yes, `compileOnlyApi`. Both are Bukkit events, which other plugins listen to with Bukkit's own event system. |
| `core` | `ForumApi` and `HttpForumApi` (the HTTP API client, built on `java.net.http`), the contract records, the job dispatcher, the poller, poll loop and backoff, the main-thread handoff, the group and status reporters, the link service | No. Gson is `compileOnly` because Paper ships it. `core` doesn't depend on `api`, because `api` needs Paper. |
| `platform:paper-plugin` | Startup, commands, config, messages, the threads, job handlers, LuckPerms access | Yes |

### Commands and permissions

| Command | Permission | Default | Does |
|---|---|---|---|
| `/link` | `craftlink.command.link` | everyone | Requests a link code and sends the clickable link |
| `/craftlink status` | `craftlink.command.status` | op | Shows the forum URL, whether the handshake passed, the last successful poll, the current backoff, and anything holding sync up, such as LuckPerms' storage |
| `/craftlink reload` | `craftlink.command.reload` | op | Reloads config and messages, then runs the handshake again |

Commands use Paper's Brigadier API, and permission names follow the playbook's `<plugin>.command.<sub>` rule (see `commands`).

### Config (`config.yml`)

- `forum-url`
- `api-key`
- `poll-interval-seconds` (default 10, minimum 2)
- `link-request-limit` (default 8; 0 or less uses the default): how many `/link` requests may wait on the forum at once
- `on-link.commands`: console commands. Placeholders: `<player>`, `<uuid>`, `<forum_user>`.

The file's comments are newly written. All player-facing text lives in `messages.yml`, including the message a player gets when their link completes (`link.linked`). The file is loaded into plugin-infrastructure's `MessageContainer` (see `localisation`). The plugin depends on `com.minecraftcitiesnetwork:plugin-infrastructure:1.0.0-SNAPSHOT` from `maven.minecraftcitiesnetwork.com`, shaded and relocated.

### Threading

The sync loop is plain sequential code on one CraftLink thread. Each cycle blocks on its forum requests in turn (claim, jobs, group reports, status), and the next cycle is scheduled only when it ends, so cycles never overlap.

- **Requests:** each is limited to 10 seconds for the whole exchange, body included. An interrupted request means "stopping", not a forum failure.
- **Job deadline:** the lease the forum gave at the claim, counted from just before the claim was sent, less 15 seconds (a request's limit plus 5 seconds), so a job's report lands while this server still holds it. Jobs left when the deadline passes aren't started: the forum hands them out again after the lease, without a request and without counting a failed attempt. The cycle's group and status reports still go out. A lease of 15 seconds or less leaves no time for any job, so the plugin treats it as a bad response and logs it.
- **Main thread:** job handlers hand their work to the main thread (commands, messages and events) through `Handoff`. The task checks the clock when it starts, so work that hasn't started by the deadline never runs, even after a stall that froze every thread; the job then fails. Once a linked job's work has started it counts as done: a failing step (such as another plugin's command, even one that throws an error such as a stack overflow) is logged and the rest still run, so a retry can't repeat what already ran. The status snapshot waits at most 5 seconds, and otherwise skips that cycle's report.
- **LuckPerms:** an offline player's load waits at most 10 seconds. A load that times out or fails means LuckPerms' storage is in trouble, not the player: the cycle starts no more jobs and the flush stops, but the status report still goes out and the poll doesn't back off, since the forum still works. One warning is logged when this starts and one line when it ends, and `/craftlink status` names the cause meanwhile. Everyone not yet reported stays marked. A `resync` job that meets it is left unreported and comes back when its lease runs out, without using an attempt, and so are the jobs not started after it; since they are still held, a full batch stopped this way waits the normal interval before the next claim. A cycle that fails to reach the forum, or meets a rejected key, clears the cause from `/craftlink status` without logging, since nothing is known about it until the forum answers again.
- **Reload:** reads its files on a thread of its own, so two reloads apply in the order they were typed, and swaps the messages in on the main thread. It swaps the settings in on the CraftLink thread between cycles and runs the next cycle at once, which starts with a handshake and a fresh backoff. A cycle never sees settings change half-way, a reply to the old key can't undo the new one, and fixing a wrong setting doesn't wait out a long backoff.
- **`/link`:** runs each request on a virtual thread of its own, so a player never waits behind a cycle. At most `link-request-limit` requests (default 8) wait on the forum at once, so a hanging forum isn't sent a connection per player; the others take their turn in order, and one that gets no turn within 10 seconds is told the forum can't be reached. A reload's new limit applies to the next request. A player has at most one request in flight; typing `/link` again while it waits shares the answer.
- **HTTP:** the client uses its own default executor, since the CraftLink thread blocks on its requests.
- **Unexpected failures:** anything else a cycle throws, even an error such as a class that no longer loads after the jar was replaced, is logged and backs off like an outage. The loop ends only when CraftLink is stopping.
- **Shutdown:** `onDisable` asks the cycle to stop between jobs (and a group flush between players) and calls off every main-thread handoff that hasn't started, since a disabled plugin can't run main-thread work. It then gives the job in hand one request's time (10 seconds) to report, interrupts the CraftLink thread, and stops the `/link` threads, the reload thread and the HTTP client.

## Error handling

| Situation | Behaviour |
|---|---|
| Forum unreachable, timeout, 5xx, or rate limited (429) | 429, 502–504, and Cloudflare's 520–526 and 530 mean the forum itself wasn't reached, so they count as an outage: no job attempt is used and no group report dropped. The poll waits twice as long each time, from `poll-interval-seconds` up to 300 seconds, and returns to normal on the next success. The console logs one warning at the start of an outage and one info line when it ends. `/link` replies that the forum can't be reached right now. |
| Handshake 401/403 (bad key or missing scope) | One clear console error naming the fix. Polling stops, and `/link` replies that linking is unavailable. The plugin stays loaded, and `/craftlink reload` tries again. |
| `api_version` mismatch | Same as above, with both versions in the message |
| `/link` when already linked | "Already linked to *forum username*" |
| A job handler throws | The plugin reports `fail` with the exception message. The job is retried, up to 10 attempts. An outage met by the handler (the forum unreachable, rate limited, a proxy's 502–504 or Cloudflare's 520–526 and 530, a rejected key, or LuckPerms unable to load players) isn't the job's fault: the plugin reports nothing, and the job comes back when its lease runs out without using an attempt. Any other 5xx may come from that one job's record, so it counts as a failure; if the whole forum is failing, the `fail` report fails too and nothing is counted. A forum outage backs off as above; a LuckPerms one doesn't (see Threading). |
| Unknown job type | `fail` with "unknown job type". This happens when the forum is newer than the plugin. |
| Unexpected response shape | Treated as a failed request (`BAD_RESPONSE`). It backs off like any failure, and the log names what was wrong. |

## Testing

- **Contract:** `contract/v1/` holds the API document and one sample JSON file per request and response.
  - The plugin's `core` tests run `HttpForumApi` against a local fake server (JDK `HttpServer`) that serves those files.
  - The add-on's `api_http.spec.js` calls each endpoint over real HTTP and checks the responses match the same files. The endpoints' rules are PHPUnit tests in `xenforo/php-tests`.
- **Plugin unit tests** (see `testing`):
  - backoff timing
  - job dispatch, including unknown types and handler failures
  - placeholder filling in on-link commands
  - config defaults and minimums
  - message keys present
- **Add-on build checks:** `build.py`, adapted from SelfServiceAPI's general version. It covers PHP syntax, classes loaded against XenForo, XenForo's real template compiler, and phrase and macro checks.
- **Add-on browser tests (Playwright):**
  - the link flow end to end, including the expired-code, already-linked and taken-UUID errors
  - unlinking from the account page
  - ACP manual link and unlink
  - checking that each step leaves the right jobs in the database (the job queue itself is PHPUnit's `JobsTest`)
  - two simulated servers claiming at once never receiving the same job (`api_http.spec.js`)
- **Import:**
  1. Add the two old `xf_user` columns to the dev forum as a fixture, matching the old add-on's final schema. The old add-on itself isn't installed: it needs a third-party `vendor/` folder, and the forum is shared with other add-ons.
  2. Seed links covering every case: hyphenated, unhyphenated, invalid, duplicate, blank name, already linked.
  3. Run the import twice and check the report, the tables, and that the old columns are unchanged.
  4. Drop the fixture columns.
- **Manual end-to-end:** `./gradlew runServer` against the dev forum.
  1. `/link`, confirm and check the commands ran.
  2. Unlink and check the event fired.
  3. Stop the forum, check the backoff messages, restart it and check recovery.
  4. Use a wrong key and check the console error.
- **Clean install:** before release, install from the built zip, run the tests, uninstall, and check that no `mcn_craftlink` tables, options or phrases remain.

## Known limitations

- **Delay.** Forum-side changes reach the game after up to one poll interval (default 10 seconds). Polling was chosen over a push connection; see Background.
- **On-link commands can run twice** in two rare cases. A server runs them and can't report `complete`, its lease runs out, *and* another server claims the job before this one reaches the forum again; a `linked` job from `/link` can only be claimed by the server where it was typed, so this needs an admin-made link. Or the server restarts or stops before it can report, since owed reports are kept in memory. Avoid on-link commands that are harmful when repeated.
- **On-link commands run on the server where `/link` was typed**, as console. Commands that need the player online fail if the player has left. The `link.linked` message is only sent if the player is still online there.
- **Events fire on one server.** `PlayerUnlinkedEvent` fires only on the server that claimed the job, not on every server.
- **Bedrock (Floodgate) players link like anyone else**, with no other special handling. Names are 1–16 letters, digits and underscores, plus one optional leading Floodgate prefix (`.`, `*` or `-`), so name columns are `varchar(17)`. A Floodgate setup with a longer custom prefix is rejected.
- **Swap both halves at once.** Moving from the old add-on means replacing both the plugin and the add-on together. Commands and permissions are new (`/link`, `craftlink.*`), so operators must update any permission setup that used the old names.
- **Each server needs its own API key.** Servers sharing a key can be handed each other's jobs, so on-link commands may run where the player isn't, and the status widget shows whichever reported last. The forum spots a shared key from the instance ID in each status report and writes it to its error log, and the plugin warns in the console and in `/craftlink status`. It can take up to two status reports (about a minute) to notice, and about 90 seconds to clear once the key is fixed.
- **A job aimed at a deleted or replaced API key is never run.** A `linked` job targets the key of the server where `/link` was typed. If that key is deleted or replaced before the server claims the job, no server can claim it, and the cleanup cron only removes failed jobs. Replace keys when no links are pending, or delete such jobs by hand.
- **The import entry is always in the ACP menu.** XenForo has no hook to hide an admin menu entry by condition, so it shows on forums that never ran the old add-on too. The page says there is nothing to import.
- **Old link history isn't kept.** The import brings only current links, not the old add-on's link codes, pending links or update history.
