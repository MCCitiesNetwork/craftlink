# CraftLink Group Sync Implementation Plan

> **Historical.** This is the plan as it was carried out. The code has changed since, so some classes and fields named here no longer exist. The specs in `../specs/` describe the current design.

**Goal:** Linked members' forum groups follow their LuckPerms groups and tracks.
**Spec:** `docs/superpowers/specs/2026-12-01-group-sync-design.md`

Conventions are as in the foundation plan. Every task writes its tests first, watches them fail, implements, runs the module's whole suite, runs `scripts/scrub-check.sh`, and commits. Nothing is released yet, so the schema changes go into the install step instead of an upgrade step, and the dev forum is reinstalled.

## Task 1: Contract additions

- `contract/v1/players-groups.request.json`: `{"uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch", "groups": ["default", "vip"], "tracks": ["donor"]}`
- `contract/v1/players-groups.response.json`: `{"success": true}`
- `contract/v1/players-groups.not-linked.response.json`: 404 with code `craftlink_not_linked`
- Contract README: the endpoint, its rules (`name` optional), and the `resync` job type with an empty payload.
- **Check:** `python3 contract/check.py`. It fails until the README lists the new files.

## Task 2: Plugin client: `reportGroups`

- **`ForumApi.reportGroups(UUID player, @Nullable String name, Set<String> groups, Set<String> tracks)`** returns `CompletableFuture<GroupReportOutcome>`, which is either `Applied` or `NotLinked`.
- **Tests, in `HttpForumApiTest`:**
  - the request body matches the sample (sorted lists), with an exact `Content-Type`
  - a 404 `craftlink_not_linked` becomes `NotLinked`
  - a null name is left out of the body
- `FakeForumApi` gains a recording `reportGroups`.

## Task 3: Plugin core: tracks and the reporter

- **`TrackRule.tracksHolding(Set<String> groups, Map<String, List<String>> tracks)`** returns the tracks that contain any held group. Group names compare in lower case, as LuckPerms stores them.
- **`GroupSource` interface:** `CompletableFuture<Optional<PlayerGroups>> load(UUID)`.
- **`GroupReporter(ForumApi, GroupSource, Logger)`:**
  - `mark(UUID)`
  - `flush()`: reports every marked player one at a time. Unmarks on `Applied` or `NotLinked`, or when the source has no such player. Keeps the player marked on a forum failure.
  - `resync(UUID)`: loads and reports now. It fails if the source can't load the player.
- **Tests:**
  - `TrackRuleTest`: a held group on a track, no held group, case
  - `GroupReporterTest`: several marks give one report; not linked unmarks; a forum failure keeps the mark; an unknown player unmarks with one warning; resync reports and fails on a missing player

## Task 4: Plugin wiring with LuckPerms

- **Catalog:** `luckperms-api = "5.5"`. The paper module depends on it `compileOnly` and `testImplementation`. `paper-plugin.yml` declares `dependencies.server.LuckPerms` with `load: BEFORE` and `required: true`.
- **`LuckPermsGroupSource`:**
  - `UserManager.loadUser(uuid)`
  - `getInheritedGroups(QueryOptions.contextual(ImmutableContextSet.empty()))` for group names
  - `TrackManager.getLoadedTracks()` for tracks
  - `getUsername()` for the name
  - Server-only, so it is verified live.
- **`GroupChangeListener`:** marks the player on `PlayerJoinEvent`, and on a LuckPerms `NodeMutateEvent` whose target is a user. The logic sits in a plain `onChange(UUID)` with a test.
- **Job handlers:** `ResyncJobHandler` calls `reporter.resync(job.player())`, and has a test. `LinkedJobHandler` gains a `Consumer<UUID> afterLink` that marks the player; its test checks the call.
- **The poll loop** calls `reporter.flush()` after `pollOnce`, and waits for both before scheduling the next poll.

## Task 5: Add-on schema

- **Install step 1** adds `minecraft_groups` blob, `minecraft_tracks` blob and `groups_date` int to `xf_mcn_craftlink_link`. It also creates `xf_mcn_craftlink_mapping` (`source_type` varchar(5), `source_name` varchar(64), `user_group_id` int; the primary key is all three, with a key on `user_group_id`).
- **Uninstall** drops the mapping table.
- **`install.js`** gains checks for the new columns and table. `uninstall_check.sh` already covers the table prefix.
- The `Link` entity gains the three columns, with JSON lists defaulting to `[]`.

## Task 6: Add-on: report endpoint and applying groups

- **Route:** an API sub-route `players` (`format="players/"`) to `MinecraftCitiesNetwork\craftlink:Players`, whose `actionPostGroups` handles the report.
- **`Service/GroupSync`:**
  - `applyReport(Link, groups, tracks, ?name)`
  - `syncUser(User, ?Link)`: managed groups are every mapped group; target groups are those mapped from the link, minus the primary group
  - `managedGroupIds()`
- **`Linker::unlink`** calls `syncUser($user, null)` after deleting the link.
- **Test `api_groups.js`:**
  - not linked → 404
  - a report adds mapped groups and stores the lists
  - losing a group removes its forum group
  - a hand-added mapped group is removed
  - unmapped and primary groups are kept
  - a track mapping applies
  - a name update, and no name keeping the old one
  - invalid input → 400
  - unlinking removes managed groups

## Task 7: Add-on: ACP mappings page, recompute and resync-all

- **Admin route** `craftlink-groups`, with actions `index`, `edit` (by source), `add`, `save`, `delete` and `resync`.
- **Admin navigation** entry under Setup, guarded by the `user` admin permission.
- **Saving or deleting a mapping** enqueues `RecomputeGroups`, a job that re-applies groups to linked users in batches of 200.
- **`resync`** queues a `resync` job for every link.
- **Test `acp_groups.js`:**
  - add a mapping in the browser, and a member with a stored matching group gets the forum group
  - edit the mapping to another forum group, and the member moves
  - delete it, and the forum group is removed
  - resync-all queues one `resync` job per link
  - the page shows a mapping whose forum group was deleted as missing
  - take screenshots

## Task 8: Add-on: import mappings

- **`LinkImporter::importMappings()`** copies the old group and track mappings when their tables exist. It inserts rows that don't exist yet, never writes to the old tables, and counts what it added in the report.
- **`import.js`** gains fixture tables for the four old mapping tables and checks the mappings it brings over, including that a second run adds nothing.

## Task 9: Contract check, live run, docs

- **`contract.js`** gains the report and not-linked shapes.
- **Live:**
  1. Install the LuckPerms jar on the test server.
  2. Map `vip` to a forum group.
  3. Link a test player by UUID in the ACP.
  4. On the console, `lp user <uuid> parent add vip`: the forum group appears.
  5. `parent remove vip`: it's removed.
  6. Resync-all from the ACP: the server handles the jobs.
- **Docs:** update the README (group sync setup, LuckPerms required) and CLAUDE.md (new tests), then push.
