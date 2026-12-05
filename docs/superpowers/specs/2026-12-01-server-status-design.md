# CraftLink: server status widget

**Status:** design, 2026-12-01
**Piece 5 of 5.** Builds on piece 1.

## Goal

A forum widget shows each game server, whether it's online, and how many players are on it, without the forum ever connecting to a game server.

## How it works

- **The plugin reports its status as part of each poll cycle,** after claiming jobs and reporting groups, but only when it changed or every 30 seconds, well inside the 60-second offline threshold:
  - players online
  - the player limit
  
  It reads these on the main thread and sends them from the CraftLink thread. A failed report fails the cycle, so the poller backs off as for any outage. Reports are sent only while connected.
- **The forum stores the last report per API key.** The key's title is the server's name.
- **A shared key is spotted.** Each report carries an instance ID the plugin makes when it starts and keeps through a reload. The forum keeps the instances that reported with each key in the last 5 minutes. When an instance reports and another one has reported since its own last report, two servers are running on one key: the reply says `shared_key: true`, and the first such report in 5 minutes is written to the forum's error log. The reply stays true for 90 seconds after the forum last saw this, so a server that reports twice between the other's reports (when its player count changes) is still told. A restart is never flagged, because the old instance stops reporting. The plugin logs a warning when this starts and an info line when it ends, and `/craftlink status` shows it while the forum answers. A reload forgets it, since the key may have changed.
- **The widget "CraftLink server status"** lists every server that reported in the last 24 hours, ordered by name. Each row shows:
  - an online or offline dot
  - the name
  - "12 / 100 players" when online, or "Offline"
  
  A server is offline when its last report is older than 60 seconds; the default poll is every 10. A footer line totals the players online. Servers whose API key was deleted drop out.

## API (version 1; additions)

| Endpoint | Samples |
|---|---|
| `POST servers/status` with `players_online`, `players_max` and an optional `instance_id` | `servers-status.request.json`, `servers-status.response.json`, `servers-status.shared-key.response.json` |

Invalid numbers (negative, or not integers) or an `instance_id` that isn't a UUID get 400 `craftlink_invalid_status`.

## Data

**`xf_mcn_craftlink_server`:** `api_key_id` (primary key), `players_online`, `players_max`, `report_date`, `shared_key_date` (when a shared key was last seen, so it is logged once).

**`xf_mcn_craftlink_server_instance`:** `api_key_id` and `instance_id` (primary key), `report_date`. Rows older than 5 minutes are removed at the key's next report.

## Plugin

- `ServerStatus` record in `core`.
- `ForumApi.reportStatus(ServerStatus, UUID instance)`, returning whether the key is shared.
- The paper module reads `Bukkit.getOnlinePlayers().size()`, and `getMaxPlayers()` on the main thread.

## Testing

- **Plugin:** the client body matches the sample.
- **Add-on:**
  - `ServerStatusTest` (PHPUnit): stores and updates a report; bad numbers get 400; a key without the scope gets 403; a shared key is flagged and logged once, three servers taking turns are each flagged, a restart is never flagged, a server reporting twice between the other's reports stays flagged, and the flag clears 90 seconds after the other server stops
  - `widget.spec.js`: browser test of the widget on a page, covering online and offline servers, the total, and a deleted key dropping out; screenshots
- **Live:** the test server appears in the widget, and shows offline about a minute after it stops.

## Known limitations

- **No player names or MOTD,** only counts.
- **The offline threshold is fixed at 60 seconds.** A server with a `poll-interval-seconds` above about 50 can flicker to offline between reports.
- **Every server whose key has the scope shows,** including test servers. Delete or revoke a test server's key to hide it.
