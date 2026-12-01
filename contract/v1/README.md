# CraftLink API, version 1

How the game server plugin and the XenForo add-on talk to each other. Both halves test against the sample files in this folder. If you change the API, change the samples in the same commit.

## Transport

- **Address.** Every request goes to `<forum-url>/index.php?api/craftlink/<path>`. This works on every forum. The shorter `/api/craftlink/...` form only works where the web server rewrites URLs.
- **Key.** Send the header `XF-Api-Key` with a XenForo **guest** API key that has the `craftlink:server` scope. Each game server has its own key, and the key's title is the server's name.
- **Bodies.** Request bodies are JSON, sent with `Content-Type: application/json` exactly. XenForo ignores the body if anything follows that, such as a charset.
- **Errors.** Errors use XenForo's standard body: an `errors` list in which each item has `code`, `message` and `params`. `params` is an object, or an empty list when there are none.
- **Version.** This is `api_version` 1. A new version is needed only for a change that breaks version 1. Adding a field to a response does not break it.

Message texts in the samples are only examples. The contract fixes the keys and the JSON types, not the wording.

## Endpoints

### `GET handshake`

Checks the key and reports the versions. The plugin calls it on start and on reload, and works only when `api_version` matches its own.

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

- Request: `jobs-claim.request.json`
- Response: `jobs-claim.response.json`, or `jobs-claim.empty.response.json` when there is nothing to do.

Job types:

| `type` | Meaning | `payload` |
|---|---|---|
| `linked` | A forum account was linked to this Minecraft account | `forum_user_id` (integer), `forum_username` (string) |
| `unlinked` | A forum account was unlinked from this Minecraft account | `forum_user_id` (integer), `forum_username` (string) |

A server that gets a type it doesn't know reports it with `fail`.

### `POST jobs/{id}/complete`

Reports a job done, and the forum deletes it. A server may complete a job after its lease ran out, as long as no other server has claimed it since.

- Response: `job-complete.response.json`
- When another server now holds the job: 404 with code `craftlink_job_not_held`. The plugin treats this as done, because that server will finish it.

### `POST jobs/{id}/fail`

Reports a job that couldn't be done. The job goes back in the queue. After 10 failures it is marked failed, written to XenForo's error log, and never handed out again.

- Request: `job-fail.request.json`
- Response: `job-fail.response.json`
- When another server now holds the job: 404 with code `craftlink_job_not_held`, as for `complete`.

### Any endpoint

- A key without the `craftlink:server` scope gets 403 with code `missing_scope`. Sample: `error.missing-scope.response.json`
