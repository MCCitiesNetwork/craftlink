# CraftLink group sync

**Status:** agreed design, 2026-12-01
**Piece 2 of 5.** Builds on piece 1 (`2026-12-01-foundation-design.md`).

## Goal

A linked member's forum groups follow their LuckPerms groups. Admins map LuckPerms groups and tracks to forum groups. Whenever a player's groups change, including while they are offline, their mapped forum groups change to match without anyone doing anything.

## Decisions

These were agreed with the user before writing:

- **Inherited groups count.** A player holds every group they inherit, not only those set on them directly.
- **Groups and tracks.** A mapping is "LuckPerms group *X*" or "LuckPerms track *Y*" → one or more forum groups. A player is on a track when they hold any group the track contains. Their position on the track doesn't matter.
- **Sync owns mapped forum groups.** A member's secondary groups that any mapping uses always match LuckPerms, so a hand-added one is removed. Forum groups no mapping uses, and the primary group, are never touched.
- **No display-group badge.** The old member-chosen badge and its colours are dropped. Showing the Minecraft username and head on posts and profiles moves to piece 4 (player display), which shows the skin heads.

## How it works

### What the plugin reports

A report is the player's UUID, their Minecraft name when the server knows it for certain, their groups and their tracks.

- **Groups:** the player's inherited groups that apply with no server or world context. Groups granted only on one server or world are ignored.
- **Tracks:** every LuckPerms track that contains at least one of those groups.
- **Name:** the name the player joined under, or the name on their link code. A report caused by a LuckPerms change or a resync has no name, and the forum keeps the one it has. The plugin never sends a placeholder name, and never uses LuckPerms' stored name, which may be in lower case.

### When it reports

- **On join.**
- **When a player's groups change in LuckPerms** (a group node is added, removed or cleared; permission and meta changes don't count), including for offline players. Only the server where the change was made sees that event, so only one server reports it.
- **After a `linked` job,** so a member gets their forum groups as soon as they link.
- **On a `resync` job** from the forum. Any server loads the player from LuckPerms, even if they're offline, and reports them.

Join, change and post-link reports are batched. The plugin collects changed players and reports them on its next poll, so a burst of changes to one player sends one report. A poll reports at most 50 players, so a backlog after an outage is worked off over several polls. A `resync` job reports at once and completes only when the forum has the report.

### The forum

`POST api/craftlink/players/groups` takes a report.

| Case | Reply |
|---|---|
| The player is linked | 200 `success: true`. Their groups and tracks are stored, their name is updated if one was sent, and their forum groups are applied. |
| The player isn't linked | 404 `craftlink_not_linked`. Nothing is stored. The plugin treats this as done. |
| Invalid UUID, name, or a non-list `groups`/`tracks` | 400, as for link codes |

**Applying groups to a member:**
1. *Managed* groups are every forum group any mapping uses.
2. *Target* groups are the forum groups mapped from the member's stored groups and tracks, excluding their primary group.
3. Their new secondary groups are their current ones minus the managed groups, plus the target groups.
4. Saved only if that changes anything.

**Storing reports** (in their own table) makes mapping edits instant. Each stored report also records which forum groups sync applied from it. Sync owns those as well as every currently mapped group, so when a mapping is deleted, the groups it gave are still removed. When an admin saves or deletes a mapping, a background job re-applies groups to every linked member from what is stored, without asking the game servers.

**Unlinking** (by the member or an admin) removes every group sync manages or applied, and deletes the stored report. **Deleting the user** only deletes the link and the stored report; the user's groups go with the user.

### Admin pages

- **Groups & permissions > CraftLink group sync** (`craftlink-groups/`, `userGroup` admin permission) lists mappings, one row per LuckPerms group or track with its forum groups. Admins add, edit and delete mappings. Editing replaces all of that source's forum groups.
- On the same page, a **Resync all linked players** button queues a `resync` job for every link, replacing any resync jobs no server has picked up yet. It's for after a restructure in LuckPerms that no node change reports, such as changing a group's parents.
- **Import from MineSync** also copies the old add-on's group mappings (`ncms_group` + `ncms_group_xf_group`) and track mappings (`ncms_track` + `ncms_track_xf_group`). They're added to CraftLink's mappings and duplicates are skipped. The report counts the mappings added.

## API changes (still version 1; all additions)

| Change | Samples |
|---|---|
| New `POST players/groups` | `players-groups.request.json`, `players-groups.response.json`, `players-groups.not-linked.response.json` |
| New job type `resync`, with an empty payload | Listed in the contract README |

## Data (add-on)

- **New `xf_mcn_craftlink_reported`:** `user_id` (primary key), `minecraft_groups` (JSON list), `minecraft_tracks` (JSON list), `applied_group_ids` (JSON list of the forum groups sync applied). A report that changes nothing isn't written again. It's a separate table so link rows stay as piece 1 wrote them, and unlinking deletes it. Nothing is released yet, so both tables are created in the install step.
- **New `xf_mcn_craftlink_mapping`:** `source_type` (`group` or `track`), `source_name` varchar(64), `user_group_id`. The primary key is all three.

## Plugin

- **LuckPerms is a required dependency** in `paper-plugin.yml`, compiled against `net.luckperms:api:5.5`.
- **`core` gains a `groups` package:**
  - `PlayerGroups` (groups, tracks)
  - a `GroupSource` interface (`load(UUID)`)
  - `GroupReporter`, which collects changed players, reports them on flush, and handles a resync
- **`ForumApi` gains `reportGroups`.**
- **The paper module gains:**
  - `LuckPermsGroupSource`, which uses `QueryOptions.contextual(ImmutableContextSet.empty())` for groups without context, and loaded tracks
  - `GroupChangeListener`, which marks players on join and on LuckPerms group changes
  - the `resync` job handler
- **The poller flushes the reporter** after each connected cycle's jobs, before the status report.
- **`LinkedJobHandler` marks the player** for a report.

## Error handling

| Situation | Behaviour |
|---|---|
| LuckPerms can't load players (slow or unreachable storage) | One WARNING when it starts and one INFO line when it ends. The flush stops and everyone not yet reported stays marked. The cycle starts no more jobs, but the status report still goes out and the poll doesn't back off. A `resync` job is left unreported and comes back when its lease runs out, without using an attempt. |
| Something about one player fails, or the forum turns one report down (400) | Logged at WARNING, and the player is unmarked so the rest still report. |
| The forum is unreachable or refusing the key during a flush | The flush stops; changed players stay marked and are retried on the next flush. The poller's backoff already covers the outage. |
| The forum answers one report with a server error (a 5xx that isn't a proxy's) | It may be a passing blip or about that one player. The player is marked again, behind everyone already waiting (players are reported in the order marked), and tried again on later flushes. After 3 server errors in a row they are dropped with a WARNING and reported again on their next change or join. A new change, or a report that gets through, starts the count afresh. The flush ends at the first server error, so a forum-wide error costs one request, and the next request to the forum backs the poll off. |
| `craftlink_not_linked` | Done. The player is unmarked. |
| A mapping names a deleted forum group | Ignored when applying. The ACP list shows it as missing. |
| A mapping is deleted or loses a forum group | The background job re-applies every linked member's stored report. Sync still owns the groups it applied earlier, so those are removed. |

## Testing

- **Plugin unit tests:**
  - the reporter's batching (several changes, one report; a connection failure keeps players marked; a turned-down report drops only that player)
  - the `resync` handler
  - the `reportGroups` client against the contract samples
  - the track rule as a plain function: tracks that contain any held group
- **Add-on tests** (PHPUnit `PlayerGroupsTest`, browser `acp_groups.spec.js`, `import.spec.js`, and `api_http.spec.js` for contract shapes):
  - applying groups (added, removed, hand-added mapped group removed, unmapped and primary groups kept)
  - tracks
  - an unlinked player
  - name update, with no name sent keeping the old name
  - a mapping edit re-applying to everyone
  - unlinking removing managed groups
  - the ACP page
  - resync-all queuing jobs
  - importing old mappings
  - contract shapes
- **Live:** LuckPerms installed on the test server. Change a player's groups with `lp user <name> parent add <group>` while they're offline, and check the forum groups follow. LuckPerms loads offline users by name or UUID, so no player has to join.

## Known limitations

- **Changing a group's parents isn't reported.** It affects many players at once and fires no per-player event. Use "Resync all linked players" afterwards.
- **Context-specific groups are ignored.** Groups granted only on one server or world don't count, because servers share one LuckPerms database and the forum has one set of groups.
- **Reports are batched to the poll interval.** Forum groups follow a change after up to one poll interval (10 seconds by default).
- **Hand-added mapped groups are removed.** This is by design: LuckPerms is the source of truth for every forum group a mapping uses.
- **The old display group isn't imported.** Its badge feature is dropped.
