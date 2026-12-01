# CraftLink: server status widget

**Status:** design, 2026-12-01
**Piece 5 of 5.** Builds on piece 1.

## Goal

A forum widget shows each game server, whether it's online, and how many players are on it, without the forum ever connecting to a game server.

## How it works

- **The plugin reports its status as part of each poll cycle,** after claiming jobs and reporting groups, but only when it changed or every 30 seconds, well inside the 60-second offline threshold:
  - players online
  - the player limit
  - the Minecraft version
  
  It reads these on the main thread and sends them from the background thread. A failed report fails the cycle, so the poller backs off as for any outage. Reports are sent only while connected.
- **The forum stores the last report per API key.** The key's title is the server's name.
- **The widget "CraftLink server status"** lists every server that reported in the last 24 hours, ordered by name. Each row shows:
  - an online or offline dot
  - the name
  - "12 / 100 players" when online, or "Offline"
  
  A server is offline when its last report is older than 60 seconds; the default poll is every 10. A footer line totals the players online. Servers whose API key was deleted drop out.

## API (version 1; additions)

| Endpoint | Samples |
|---|---|
| `POST servers/status` with `players_online`, `players_max`, `version` | `servers-status.request.json`, `servers-status.response.json` |

Invalid numbers (negative, or not integers) get 400 `craftlink_invalid_status`.

## Data

**`xf_mcn_craftlink_server`:** `api_key_id` (primary key), `players_online`, `players_max`, `version` varchar(32), `report_date`.

## Plugin

- `ServerStatus` record in `core`.
- `ForumApi.reportStatus(ServerStatus)`.
- The paper module reads `Bukkit.getOnlinePlayers().size()`, `getMaxPlayers()` and `getMinecraftVersion()` on the main thread.

## Testing

- **Plugin:** the client body matches the sample.
- **Add-on:**
  - `api_status.js`: stores and updates a report; bad numbers get 400
  - `widget.js`: browser test of the widget on a page, covering online and offline servers, the total, and a deleted key dropping out; screenshots
- **Live:** the test server appears in the widget, and shows offline about a minute after it stops.

## Known limitations

- **No player names or MOTD,** only counts.
- **The offline threshold is fixed at 60 seconds.** A server with a `poll-interval-seconds` above about 50 can flicker to offline between reports.
- **Every server whose key has the scope shows,** including test servers. Delete or revoke a test server's key to hide it.
