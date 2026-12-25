# CraftLink API, version 1

How the game server plugin and the XenForo add-on talk to each other. Both halves test against the sample files in this folder. If you change the API, change the samples in the same commit.

## Transport

- **Address.** Every request goes to `<forum-url>/index.php?api/craftlink/<path>`. This works on every forum. The shorter `/api/craftlink/...` form only works where the web server rewrites URLs.
- **Key.** Send the header `XF-Api-Key` with a XenForo **guest** API key that has the `craftlink:server` scope. Each game server must have its own key, and the key's title is the server's name. Servers sharing a key get each other's jobs, so the forum warns about it (see `POST servers/status`).
- **Bodies.** Request bodies are JSON, sent with `Content-Type: application/json` exactly. XenForo ignores the body if anything follows that, such as a charset.
- **Upgrades.** While a new version's files are on the forum but not installed yet, every game server call gets 503 with code `craftlink_upgrading`. During the install itself, XenForo answers 404 with code `endpoint_not_found` instead. Try again later after either, as after any 5xx.
- **Errors.** Errors use XenForo's standard body: an `errors` list in which each item has `code`, `message` and `params`. `params` is an object, or an empty list when there are none.
- **Version.** This is `api_version` 1. A new version is needed only for a change that breaks version 1. Adding a field to a response does not break it.

Message texts in the samples are only examples. The contract fixes the keys and the JSON types, not the wording.

## Endpoints

### `GET handshake`

Checks the key and reports the versions. The plugin calls it on start and on reload, and works only when `api_version` matches its own.

`features` lists what the forum offers beyond version 1's first calls. A forum without the list offers none of them. `batch` means `POST players/groups-batch` and `POST jobs/complete-batch` exist; without it, the plugin makes the single calls instead. `punishments` means the three `punishments/` calls exist; without it, the plugin sends no punishments. `actions` means `POST jobs/{id}/result` exists, and that claims and status reports take the fields for staff actions; without it, the plugin offers none. `appeals` means `POST appeal-codes` exists. It is listed even while appeals are turned off. `votes` means `POST votes/batch` exists; without it, the plugin keeps its votes for later.

- Response: `handshake.response.json`

### `POST link-codes`

Creates a one-time link code when a player types `/link`. The code lasts for the forum's "Link code lifetime" option, 10 minutes by default. A new code for the same player replaces the old one.

- `uuid` is a Minecraft UUID, with or without hyphens. `name` is 1–16 letters, digits or underscores, with an optional leading Floodgate prefix (`.`, `*` or `-`).
- Request: `link-codes.request.json`
- Response: `link-codes.response.json`. `expires_at` is a Unix time.
- When the Minecraft account is already linked: 409 with code `craftlink_already_linked` and the forum username in `params`. Sample: `link-codes.already-linked.response.json`
- Invalid input: 400 with code `craftlink_invalid_uuid` or `craftlink_invalid_name`.

### `POST jobs/claim`

Claims queued work for this server. A claimed job is held for `lease_seconds` (60). If the server doesn't finish it in time, another server may claim it. `limit` is clamped to 1–50 and defaults to 20.

- `types` is optional: the job types this server can do now. Without it, the forum hands out only `linked`, `unlinked` and `resync`, so an older plugin never gets a staff action. Types the forum doesn't know are ignored. Staff actions are handed out before other jobs.
- Request: `jobs-claim.request.json`; with types, `jobs-claim.types.request.json`
- Response: `jobs-claim.response.json`; with staff actions, `jobs-claim.actions.response.json`; `jobs-claim.empty.response.json` when there is nothing to do.
- When `types` isn't a list of strings: 400 with code `craftlink_invalid_batch`.

Job types:

| `type` | Meaning | `payload` |
|---|---|---|
| `linked` | A forum account was linked to this Minecraft account | `forum_user_id` (integer), `forum_username` (string) |
| `unlinked` | A forum account was unlinked from this Minecraft account | `forum_user_id` (integer), `forum_username` (string) |
| `resync` | The forum wants this player's groups reported again | empty |
| `punishment_action` | Staff want this punishment lifted or changed | see below |
| `deportation_action` | The same, for a deportation | see below |

A server that gets a type it doesn't know reports it with `fail`.

The payload of a staff action:

- `source` and `id` name the punishment, as in `POST punishments/batch`. `type` is `ban`, `mute`, `warn` or `deportation`.
- `action` is `lift` or `change`.
- `changes` holds the new `reason`, the new `ends_at`, or both, and `expected` holds the values staff saw for the same fields. A field that is missing isn't changed. An `ends_at` of null means permanent. For a lift, both are empty objects.
- `operator` is the staff member: `name` is their forum name, and `uuid` their linked Minecraft account, or null.

A staff action is answered with `result`, not `complete`. A server that can't tell what happened reports nothing, and the job is handed out again when its lease runs out. The forum stops handing it out 15 minutes after staff asked.

### `POST jobs/{id}/complete`

Reports a job done, and the forum deletes it. A server may complete a job after its lease ran out, as long as no other server has claimed it since.

- Response: `job-complete.response.json`
- When another server now holds the job: 404 with code `craftlink_job_not_held`. The plugin treats this as done, because that server will finish it.

### `POST jobs/complete-batch`

Reports up to 50 jobs done in one request, by `ids`, a list of job ids. The forum completes those this server holds, by the same rule as `complete`, and ignores the rest, which another server now holds or which are already gone. Needs the `batch` feature.

- Request: `jobs-complete-batch.request.json`
- Response: `jobs-complete-batch.response.json`
- When `ids` isn't a list of 1–50 whole numbers: 400 with code `craftlink_invalid_batch`.

### `POST jobs/{id}/fail`

Reports a job that couldn't be done. The job goes back in the queue. After 10 failures it is marked failed, written to XenForo's error log, and never handed out again.

- Request: `job-fail.request.json`
- Response: `job-fail.response.json`
- When another server now holds the job: 404 with code `craftlink_job_not_held`, as for `complete`.

### `POST jobs/{id}/result`

Gives the final answer to a staff action. Needs the `actions` feature.

- `code` is `done`, `already_lifted` (a lift found it lifted already) or `refused`.
- `reason` says why it was refused, and is null otherwise: `expired`, `not_found`, `changed_since` (it has neither the expected value nor the new one), `is_deportation` (a mute that is a deportation, which this server can't act on as a mute), `not_deported`, `mute_not_active`, `mute_unknown` (the player is deported, but no mute is stored for it), `invalid` or `failed`.
- `warnings` lists what was left over after `done`: `mute_not_ended`, `mute_not_updated`, `group_not_removed` or `other`.
- `punishment` is how it is now: `reason`, `ends_at` (null when permanent) and `lifted`. It is null when the punishment is gone or couldn't be read.
- Request: `jobs-result.request.json`; with a warning, `jobs-result.warning.request.json`; refused, `jobs-result.refused.request.json`; when the punishment is gone, `jobs-result.gone.request.json`
- Response: `jobs-result.response.json`
- An answer counts once, from the server that claimed the job last, even after its lease or the 15 minutes. Otherwise: 404 with code `craftlink_job_not_held`, as for `complete`, which the plugin treats as done.
- Malformed request: 400 with code `craftlink_invalid_result`.

### `POST players/groups`

Reports a player's LuckPerms groups and tracks. The forum stores them on the player's link and applies the mapped forum groups.

- `uuid` as for link codes. `name` is optional; leave it out when the server doesn't know the name, and the forum keeps the one it has. `groups` and `tracks` are lists of names; either may be empty.
- Request: `players-groups.request.json`
- Response: `players-groups.response.json`
- When the player isn't linked: 404 with code `craftlink_not_linked`. Nothing is stored, and the plugin treats it as done. Sample: `players-groups.not-linked.response.json`
- Invalid input: 400 with code `craftlink_invalid_uuid`, `craftlink_invalid_name` or `craftlink_invalid_groups`.

### `POST players/groups-batch`

Reports up to 50 players' groups in one request. `players` is a list of items, each shaped like the body of `POST players/groups`. The forum checks and stores each one on its own, so a refused or failing player holds up no one. Needs the `batch` feature.

- Request: `players-groups-batch.request.json`
- Response: `players-groups-batch.response.json`. `results` has one item per player, in the order sent: the `uuid` as sent, and `code`. `code` is null when the groups were stored, the code `POST players/groups` would refuse the player with (`craftlink_not_linked`, `craftlink_invalid_uuid`, `craftlink_invalid_name`, `craftlink_invalid_groups`), or `craftlink_report_failed` when storing failed on the forum, which is written to its error log.
- When `players` isn't a list of 1–50 objects: 400 with code `craftlink_invalid_batch`.

### `POST servers/status`

Reports this server's player counts. The plugin sends it when they change, and at least every 30 seconds. The forum keeps the latest report per API key, and its status widget treats a server as offline when the last report is more than 60 seconds old.

- `players_online` and `players_max` are integers of 0 or more.
- `instance_id` is a UUID the plugin makes each time it starts, and keeps through a reload. It is optional: without it the report is stored, and `shared_key` is always false.
- `shared_key` is true when another running server also reports with this key. The forum sees this when another instance has reported since this instance's last report, within the last 5 minutes, and then answers true for 90 seconds after it last saw it. A restarted server is never flagged, because its old instance stops reporting. The forum writes the first report of a shared key in a while to its error log.
- `actions` is optional: the staff actions this server can carry out now, `punishment`, `deportation` or both. The forum uses it to say when no server can act. A report without it clears it.
- Request: `servers-status.request.json`; with actions, `servers-status.actions.request.json`
- Response: `servers-status.response.json`; with a shared key, `servers-status.shared-key.response.json`
- Invalid input, including an `instance_id` that isn't a UUID, or `actions` that isn't a list of strings: 400 with code `craftlink_invalid_status`.

### `POST punishments/lease`

Asks for the lease on a punishment source, or renews it. One server at a time reads history for the forum. The forum gives the lease to one server for `lease_seconds` (90), and that server renews it each cycle. Needs the `punishments` feature, like the next two calls.

- `source` is `libertybans`. `instance_id` is as in `POST servers/status`, but required. `labels` lists what the server recognises beyond the source's own types: `["deportation"]`, or an empty list.
- `cursor` is the last punishment the forum has taken from history, or null to start from the beginning. The holder uses the cursor from every answer, never one it remembers, because the forum may reset it.
- `full_read` is true while history is being read from the start.
- When a label is sent for the first time, the forum resets the cursor, so that older punishments get it too.
- Request: `punishments-lease.request.json`
- Response: `punishments-lease.response.json`; before anything was read, `punishments-lease.first.response.json`; when another server holds the lease, `punishments-lease.refused.response.json`
- Malformed request: 400 with code `craftlink_invalid_batch`.

### `GET punishments/open`

Lists the punishments the forum holds as open: neither lifted nor past their end, and not kicks. Up to 500 at a time, by ID.

- `source`, and `after`: the last ID of the previous page, or 0.
- Response: `punishments-open.response.json`. `ends_at` is null when permanent. `more` is true when another page follows.
- Malformed request: 400 with code `craftlink_invalid_batch`.

### `POST punishments/batch`

Sends up to 50 punishments and up to 50 removals.

- `source` and `instance_id` as for the lease.
- `punishments` is a list. In each item:
  - `id` is the source's own ID, 1 or more. `type` is `ban`, `mute`, `warn`, `kick` or `deportation`. `uuid` is the player's.
  - `name`, and everything about staff, may be null when not known. A console has a null UUID and the name `Console`, in `staff_*` and in `lifted_by_*`.
  - `started_at`, `ends_at` and `lifted_at` are whole numbers of 1 or more. `ends_at` is null when permanent, and `lifted_at` when not known. The order of the dates isn't checked.
- `removed` is a list of IDs that are gone from the source's history.
- `cursor` is the last punishment read from history, sendable or not. `history_end` is true when the read reached the end; after a full read, the forum then deletes what the read didn't find, unless that is 20 or more and over half.
- Only the lease holder may send `cursor`, `history_end` or `removed`. From anyone else, the whole request gets 409 with code `craftlink_lease_not_held`, and nothing is stored. Sample: `punishments-batch.lease-not-held.response.json`
- Any server may send punishments. For one the forum already has, a server without the lease can only fill in what isn't known, mark it lifted, or turn a mute into a deportation, because its report may be old.
- Sending the same punishment twice changes nothing, and a report without a name or who lifted it never clears one. Once a punishment is lifted, a later report can't change when or by whom. The lease holder can reopen one, but not within 5 minutes of a known lift, because the list it read may be older.
- Request: `punishments-batch.request.json`
- Response: `punishments-batch.response.json`. `results` has one item per punishment, in the order sent: the `id` as sent, and `code`. `code` is null when it was stored, `craftlink_invalid_punishment` (a bad type, date or ID), `craftlink_invalid_uuid`, or `craftlink_report_failed` when storing failed on the forum, which is written to its error log. Only the last is worth sending again. A request with one of those doesn't move the cursor or end a full read, whatever `cursor` and `history_end` say.
- `punishments`, `removed`, `cursor` and `history_end` may each be left out or empty, but a request with none of them is malformed: 400 with code `craftlink_invalid_batch`.

### `POST appeal-codes`

Asks what to show a banned player on the ban screen. Needs the `appeals` feature.

- `uuid` and `name` as for link codes.
- `url` is the forum's Appeals page. `code` is eight characters with a hyphen in the middle, which the player types there, and `expires_at` is when it stops working. Asking again for the same player gives the same code with a later expiry.
- When the player is already linked, `code` and `expires_at` are null, because logging in is enough.
- Request: `appeal-codes.request.json`
- Response: `appeal-codes.response.json`; already linked, `appeal-codes.linked.response.json`
- While appeals are turned off: 403 with code `craftlink_appeals_off`. Sample: `appeal-codes.off.response.json`
- Invalid input: 400 with code `craftlink_invalid_uuid` or `craftlink_invalid_name`.

### `POST votes/batch`

Reports votes from vote sites, 1 to 50 of them. Needs the `votes` feature.

- `id` is a UUID the server makes for each vote. The same `id` counts once, so a request can be repeated safely.
- `uuid` and `name` as for link codes. The server finds the UUID; a vote for a player it can't find isn't sent.
- `site` is the name the vote site gave, 1 to 100 characters. `voted_at` is when the server received the vote, a Unix time of 1 or more. A later time than now counts as now.
- A second vote by the same player on the same site within an hour isn't counted. Its `code` is null all the same.
- The voter's IP address is never sent.
- Request: `votes-batch.request.json`
- Response: `votes-batch.response.json`. `results` has one item per vote, in the order sent: the `id` as sent, and `code`. `code` is null when the server is done with the vote, `craftlink_invalid_uuid` (`uuid`), `craftlink_invalid_vote` (anything else that is wrong), or `craftlink_report_failed` when storing failed on the forum, which is written to its error log. Only the last is worth sending again.
- When `votes` isn't a list of 1 to 50 items: 400 with code `craftlink_invalid_batch`.

### Any endpoint

- A key without the `craftlink:server` scope gets 403 with code `missing_scope`. Sample: `error.missing-scope.response.json`
