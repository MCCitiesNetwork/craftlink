# Punishments portal

**Status:** approved 2026-12-24, with the Deported notice added
**Release 1 of 3**, planned as 0.2.0. Release 2 is staff actions and appeals. Release 3 is votes through NuVotifier. Each gets its own spec.

## Goal

The forum shows the punishments given on the game servers: bans, mutes, warnings and kicks from LibertyBans, and deportations from the Deportation plugin.

When this release is done:

- People with permission can open a **Punishments** page, search it by player and filter it.
- Each punished player has a page with their full history, whether or not they have a forum account.
- A linked member's forum profile has a **Punishments** tab. Members can always see their own.
- Punishments from before the update are there too.
- A linked member who is deported has a **Deported** notice under their Minecraft name, for those allowed to see it.

This release only shows punishments. Nothing on the forum can give, change or lift one, and an in-game punishment never restricts a forum account.

## Background and constraints

- **Several game servers, no proxy, one LibertyBans database.** Every server sees the same punishments under the same IDs. The servers also share one Deportation database.
- **Forums run CraftLink 0.1.x**, so table changes need an upgrade step, and an old plugin must keep working with a new forum and the reverse.
- **LibertyBans and Deportation stay optional.** CraftLink must run without either.

The live servers run LibertyBans 1.2.0-M1, which Deportation also builds against, so that is the version to test on. What was checked in it (stable 1.1.4 has the same calls and fires its events in the same places, so it should work too):

| Fact | Effect on the design |
|---|---|
| `PostPunishEvent` and `PostPardonEvent` fire only for commands typed on that server. They don't fire for punishments made through the API, such as Deportation's mutes, or for those made on other servers. | Events can't be the source. CraftLink compares LibertyBans' data with the forum's, and uses events only to be quicker and to learn who lifted a punishment. |
| Lifting a punishment removes it from the active list and keeps it in history. Who lifted it, and when, isn't stored. | The portal names who lifted a punishment only when an event told CraftLink. |
| Expunging a punishment deletes it from history. | A punishment that disappears from history is deleted from the forum. |
| Kicks are never on the active list. | A kick has no active, expired or lifted state. |
| `seekAfter(start, id)` includes the punishment it is given. | Each read asks for 51 from the cursor and skips the one the cursor names, so a page always moves forward. |
| A victim can be an IP address, or a player and an address together. | See "Privacy". |

What Deportation 2.2.2, already released, offers:

- `DeportationApi.deportation(uuid)` gives a player's current deportation, from memory.
- `PlayerDeportedEvent` and `PlayerUndeportedEvent` fire on every server that shares the database. The operator is null for the console, so a null operator is treated as "not known".
- Every deportation is also a LibertyBans mute, whose reason is `Deportation: <reason> (Expiry: <date or None>)`. When staff end it early, ` - Completed <date>` is added. One that runs out may or may not get it, depending on whether the mute had already expired.
- It has no call for past deportations, so those are recognised by that wording, which hasn't changed since 2.0.0. No new Deportation release is needed.

## Approach

The game servers send punishments to the forum through CraftLink's API, and the forum keeps its own copy.

**Rejected: the forum reads the LibertyBans database itself.** It would show changes at once and need no copy. But the web server would need access to the game database, a LibertyBans update could change the tables and break the portal, and release 2's staff actions need the plugin anyway.

**Rejected: building the integrations into the main jar.** It means fewer files, but the module jars let a server owner choose what a server reports, and a fault in one integration can't stop CraftLink from starting.

## Modules

CraftLink loads optional jars from `plugins/CraftLink/modules/`, with plugin-infrastructure's module system.

| Jar | Needs | Does |
|---|---|---|
| `craftlink-libertybans-<version>.jar` | LibertyBans | Supplies punishments |
| `craftlink-deportation-<version>.jar` | Deportation, and the LibertyBans module | Recognises which mutes are deportations |

- **No settings.** Neither module has a config file, so both are `reloadable: false`.
- **A missing plugin is not an error.** The module logs one line and does nothing. The Deportation module without the LibertyBans module does nothing, and CraftLink logs a warning. CraftLink checks this once all modules have started, because they load in no fixed order.
- **`paper-plugin.yml`** gains `LibertyBans` and `Deportation`, each with `load: BEFORE`, `required: false` and `join-classpath: true`.
- **Classes from those plugins** appear only in each module's binding class, never in its entry class.
- **Start order.** `onEnable` starts the modules after everything is wired and before the first sync cycle, so the first cycle already knows what the server can report.
- **Stop order.** `onDisable` stops the sync threads first, then the modules. The playbook stops modules first, but here the CraftLink thread calls module code, and a stopped module must not be called.
- **A module that fails to load** is logged and skipped. CraftLink starts without it.

### New code

| Where | What |
|---|---|
| `core`, package `punishment` | `PunishmentRecord`; `PunishmentSource`, which the LibertyBans module implements; `PunishmentLabeller`, which the Deportation module implements; `PunishmentRegistry`, where modules add and remove both; `PunishmentSync`, the follow-up that runs each cycle. No Paper and no LibertyBans types, so it is unit tested. |
| `core`, `ForumApi` | The three calls below |
| `platform/paper-plugin` | The module manager, and `CraftLinkPlugin.punishments()`, which returns the registry |
| `modules/libertybans`, `modules/deportation` | The two modules |
| `buildSrc` | A shared convention for module builds, using the existing relocation list |

`/craftlink status` gains one line per punishment source: whether this server is the one syncing, and when it last did. It needs new keys in `messages.yml`.

## How punishments reach the forum

### One server syncs

Every server with the LibertyBans module asks the forum for the **lease**. The forum gives it to one server for 90 seconds, and that server renews it each cycle. If it stops, another server gets it when the lease runs out. A server that stops being the holder forgets its working copy.

The forum also stores the **cursor**: the start time and ID of the last punishment taken from history. The holder takes the cursor from every answer to its lease request, never from memory, so a new holder carries on from the same place and a reset takes effect in the next cycle.

### Each cycle, the server holding the lease

1. **Sends new punishments.** It reads up to 50 punishments after the cursor from LibertyBans history, oldest first. It sends them, and the forum moves the cursor to the last one. When there are none, it sends nothing, except to tell the forum that a full read has reached the end (see "Rebuild"). One stored late, behind the cursor, is found by step 2. The first sync is the same step, starting from nothing. While full pages keep coming, the next cycle starts after 2 seconds, as it does for jobs. A page with nothing to send, such as 50 punishments on IP addresses alone, still moves the cursor.
2. **Checks the open punishments, once a minute.** This waits until step 1 has caught up, so a first import isn't slowed by sending the same punishments twice. "Open" means neither lifted nor past its end date. The server reads LibertyBans' active list and compares it with what the forum holds as open:

   | Found | Sent to the forum |
   |---|---|
   | Active, but not open on the forum | The punishment |
   | Active, but its reason or end date changed | The punishment, updated |
   | Open on the forum, but no longer active | The punishment, marked lifted |
   | Open on the forum, but gone from history | A removal |

   The server fetches the forum's open list at its first check after getting the lease, and again every 10 minutes, because another server's late report may have added to it. In between it keeps its own copy, so a minute without changes sends nothing. When a check finds more than 50 changes, it sends 50 each cycle.

A punishment read from history is marked lifted when it isn't a kick, isn't on the active list and hasn't passed its end date. Two margins of a minute allow for clock differences between servers. One that started less than a minute before the active list was read, or after it, counts as active until the next check. One that ends less than a minute from now isn't marked lifted, so it shows as expired once its end passes.

**Protection against an empty database.** If 20 or more open punishments, and more than half of them, are gone from history in one check, none are removed. The server logs a warning, and `/craftlink status` shows it. This stops a server connected to the wrong or an empty database from clearing the portal.

### Events

These work on every server, with or without the lease:

- **LibertyBans' punish and pardon events:** the punishment is sent in the next cycle. A pardon includes who lifted it.
- **Deportation's events:** each server with both modules finds the player's mute and sends it as a deportation in the next cycle, whether or not it holds the lease. A release by a known staff member is sent with their name.

An event only makes an update quicker or adds a name. If one is lost, for example in a restart, the regular sync still brings the punishment to the forum.

### Deportations

A LibertyBans mute is shown as a deportation, once, and never as both. The Deportation module recognises a mute as one when:

- its reason starts with `Deportation: `, or
- it is active, given to the player alone, Deportation says the player is currently deported, both end at the same time (within 2 seconds), and the mute is over a minute old, so that every server has heard of a release just before it. "Active" here means on an active list read in the same cycle, because the label can't be undone. A mute on a player and their address is one that staff gave.

The added text is removed from the reason, and for an active deportation the reason and end date come from Deportation. A past one keeps its own, even when the player is deported again now. Once the forum has a punishment as a deportation, a later report calling it a mute can change only its end date and whether it is lifted, not its type or reason. A server without the Deportation module therefore can't undo the label. Install the same modules on every server all the same.

When a server first reports that it recognises deportations, the forum resets the cursor. History is then read again, and older deportations get their label even when the module was installed later.

### Threads

- **The CraftLink thread** runs the sync, one step at a time, as it does group reports. It waits at most 10 seconds for each LibertyBans answer.
- **LibertyBans' events** arrive on its own threads and **Deportation's** on the main thread. Both only add to a thread-safe list, which the next cycle empties. Neither waits for the forum or the database.
- **Stopping:** the sync checks between requests whether CraftLink is stopping, like the group flush.

### Failures

| Situation | What happens |
|---|---|
| The forum can't be reached | The cycle backs off as it does today. The cursor doesn't move, so nothing is skipped. |
| The forum can be reached, but fails a request about punishments | Only the punishment sync waits, and tries again every minute. Linking, groups and status carry on. |
| A firewall in front of the forum turns a batch down | They are sent in ever smaller parts. One that is still turned down by itself is left out, logged and tried again every 10 minutes. A full read doesn't end before that, and a server that takes over part-way starts the read again, because it can't know what was left out. |
| The forum can't store a punishment | The cursor stays until it is stored or given up on after three tries. What was given up on is tried again every 10 minutes, and a full read doesn't end before that. |
| LibertyBans doesn't answer within 10 seconds | Handled as an `Outage`, like LuckPerms today: the sync is held up, shown in `/craftlink status`, and tried again. Linking, groups and status carry on. Until LibertyBans answers, this server doesn't ask for the lease, so another can take over. |
| One punishment is refused | The forum's answer names it. The server logs it and carries on with the rest. |
| A module throws an unexpected error | Logged once, and that source stops until a restart. The rest of the cycle runs. |
| The forum is older than the plugin | The handshake doesn't list `punishments`, so the sync doesn't run, and one line is logged. After updating the forum, run `/craftlink reload` on each server. |
| The plugin is older than the forum | It never calls the new endpoints. The portal stays empty. |

## API (contract v1, additions only)

`GET handshake` lists `punishments` in `features`. Each call has samples in `contract/v1/`.

**`POST punishments/lease`** asks for or renews the lease.
- Request: `source` (`libertybans`), `instance_id` (as in `servers/status`), `labels` (a list, `["deportation"]` or empty).
- Response: `granted`, `lease_seconds`, `cursor`, which is null or has `started_at` and `id`, and `full_read`, which is true while history is being read from the start.

**`GET punishments/open`** lists the punishments the forum holds as open, up to 500 at a time.
- Request: `source`, and `after`, the last ID of the previous page or 0.
- Response: `punishments`, each with `id`, `type`, `reason` and `ends_at`; and `more`.

**`POST punishments/batch`** sends up to 50 changes.
- Request: `source`; `instance_id`; `punishments`; `removed`, a list of IDs; and, from the lease holder, optionally `cursor` and `history_end`, which is true when the read reached the end of history.
- Any of the three may be left out or empty, so a request can carry only a cursor, only `history_end` or only `removed`. One with nothing at all is malformed.
- Each punishment has `id`, `type` (`ban`, `mute`, `warn`, `kick` or `deportation`), `uuid`, `name`, `reason`, `staff_uuid`, `staff_name`, `started_at`, `ends_at` (null when permanent), `lifted`, `lifted_at`, `lifted_by_uuid` and `lifted_by_name`. Names and everything about staff may be null.
- Response: `results`, one per punishment in order, with `id` and `code`. `code` is null when it was stored, or `craftlink_invalid_punishment` (a bad type, date or ID), `craftlink_invalid_uuid`, or `craftlink_report_failed` when storing failed on the forum. The first two aren't tried again. The last is tried up to three times, like group reports.
- Any server may send punishments. Only the lease holder may send `cursor`, `history_end` or `removed`. Otherwise the whole request gets 409 `craftlink_lease_not_held`, and nothing is stored.
- A report from a server without the lease may be old, for example when that server couldn't reach the forum for a while. So for a punishment the forum already has, it can only fill in missing names, mark it lifted, or turn a mute into a deportation. It never opens it again or changes its reason or end date otherwise.
- A malformed request gets 400 `craftlink_invalid_batch`.

Sending the same punishment twice changes nothing. A report without `lifted_by` or a name never clears one the forum already has.

## Forum

### Data

Two new tables, added to `installStep1` and to a new upgrade step for 0.2.0, and dropped on uninstall.

| Table | Columns | Keys |
|---|---|---|
| `xf_mcn_craftlink_punishment` | `punishment_id`, `source`, `source_id` (bigint), `punishment_type`, `minecraft_uuid`, `minecraft_name`, `reason`, `staff_uuid`, `staff_name`, `start_date`, `end_date` (0 = permanent), `is_lifted`, `lifted_date` (0 = not known), `lifted_by_uuid`, `lifted_by_name`, `report_date` | Primary `punishment_id`; unique (`source`, `source_id`); (`minecraft_uuid`, `start_date`); (`start_date`, `source_id`); (`punishment_type`, `start_date`, `source_id`); (`minecraft_name`) |
| `xf_mcn_craftlink_punishment_sync` | `source`, `api_key_id`, `instance_id`, `lease_until`, `cursor_start`, `cursor_id`, `labels`, `read_started` (0 = no full read running), `removal_held` | Primary `source` |

A punishment belongs to the Minecraft account, not the forum account. Unlinking or deleting a member keeps it.

**State** is worked out when shown and isn't stored: a kick has none; otherwise it is **Lifted** if lifted, **Expired** once the end date has passed, and **Active** if neither.

### Pages

- **`punishments/`**: newest first, 25 per page. Each row shows the player's head and name, type, reason, staff member, date, length and state. Above the list is a tab for each type (All, Bans, Mutes, Warnings, Kicks, Deportations). Under the tabs are the states (All, Active, Expired, Lifted) as links, and a search box for the Minecraft name. Tab, state and search work together. Kicks have no states.
- **`punishments/player/<uuid>/`**: the same rows for one player, with a link to their forum profile if they are linked.
- **Profile tab**: the same rows on a linked member's profile. The tab is hidden when the member has no punishments.

The search matches the start of a name, on both the name in the punishment and the player's current linked name. Where the name isn't known, the row says **Unknown player** and links to the player page.

On a phone each row stacks into a few lines. Reasons are plain text typed by staff: they are escaped and never read as BB code or HTML. The pages ask search engines not to index them.

### Deported notice

Wherever a linked member's Minecraft name shows (beside posts and direct messages, on their profile and in their hover card), a deported member also has a small red label under it: **Deported**, or **Deported until 3 Jan 2027** when it has an end date. For those who can view the portal, it links to the player's page, which has the reason. The notice itself never shows the reason.

Everyone who can view the forum sees it, including guests and the deported member.

It goes away when the deportation is lifted or its end date passes. A page looks up all linked members who are deported in one query, and only when the viewer may see the notice and the page shows a linked member.

### Navigation

A **Punishments** entry is added to the forum's navigation, shown only to people who can view the portal. It needs a new `_data/navigation.xml`.

### Permissions

| Permission | Allows | Given on install and upgrade to |
|---|---|---|
| View punishments | The portal, player pages and the tab on everyone's profile | Groups and moderators that can view warnings |
| View who gave punishments | Staff names, including who lifted a punishment | The same |
| View Deported notices | The Deported notice | Groups that can view the forum, so everyone, guests included |

The first two sit in a moderator permission group of their own, **CraftLink moderator permissions**. XenForo usually gives "View warnings" to each moderator, not to a group, so moderators appointed later don't get these by themselves. This way they are listed when a moderator is appointed or edited, as well as on each group's permissions.

Members always see their own punishments in their own profile tab, without staff names unless they hold the second permission. To make the portal public too, give **View punishments** to the Registered and Guest groups. The notice has its own permission, beside "Can link a Minecraft account", so it can be public while the portal isn't, or be hidden from a group.

### Rebuild

**ACP > Tools > Data maintenance > CraftLink punishments** shows which server is syncing and when it last did, and has one button, **Read all punishments again**. It resets the cursor, so history is read again and every punishment is updated. It also ends the current lease, so a request already on its way can't undo the reset. The next request for the lease is granted.

When a full read reaches the end of history, the forum deletes the punishments it holds that the read didn't find, such as ones expunged after they expired. The same protection applies: if that would delete 20 or more, and more than half, it deletes none and this page says so. A full read for newly recognised deportations ends the same way.

## Privacy

- **IP addresses never leave the game server.** A punishment on an address alone isn't sent. One on a player and an address is sent as the player's only.
- **Reasons are sent as written.** An address or private detail that staff type into a reason will show to everyone who can view the portal. The README says so.
- **Names** come from LibertyBans, which may look an unknown one up with Mojang, as it already does for its own commands. A name that takes too long is left out.

## Conventions

The playbook skills `modules`, `threading`, `localisation` (the new status lines), `testing` and `release` apply. The one departure is the stop order, explained under "Modules".

## Testing

Each item is written test-first.

- **`core` unit tests**, with a fake source and `FakeForumApi`: paging, including more than 50 punishments in the same second; a cursor reset while holding the lease; every row of the comparison table; the empty-database protection; losing the lease part-way; an outage; a refused punishment; an older forum.
- **Module unit tests:** turning LibertyBans punishments into records, including kicks, permanent ones and each kind of victim, with a check that no address appears in a record; recognising deportations, using Deportation's real wording.
- **Contract:** samples for the three calls, tested by both halves.
- **PHPUnit:** storing, repeating and never-clearing rules; the lease between two servers; the cursor; a batch with only a cursor, only an end or only removals; a full read and its deletions; the empty-database protection; state; permissions; that deleting a member keeps the punishments.
- **Playwright:** the portal, search, filters, player page and profile tab as a guest, a member, a punished member and a moderator; staff names hidden without the permission; the Deported notice on a thread with several posters, as a guest, a member, the deported member and a moderator, and for a member with one old and one current deportation; a reason containing HTML; navigation shown and hidden.
- **Layout:** screenshots checked at 390, 1280, 1600, 1920 and 2560 wide, at full width, and in dark mode.
- **Upgrade:** 0.1.5 to 0.2.0 on the test forum, after which an existing moderator can open the portal at once, then a clean install and uninstall with nothing left behind.
- **By hand on a live server**, since unit tests can't cover it: two servers on one LibertyBans database with Deportation. Ban, unban, change a reason, expunge, deport, undeport, stop the syncing server, and import an existing history. Run it on LibertyBans 1.2.0-M1. Import more than 51 punishments and compare the forum's count with LibertyBans' own.

## Documentation and release

- `README.md`: the modules, permissions, privacy notes, and which files go where. `contract/v1/README.md`: the three calls. `CLAUDE.md`: the new Gradle modules.
- A release now has four files: the add-on zip, the plugin jar and the two module jars. CI builds all of them.
- **Update order:** the forum first, then the servers. The other order also works, but the portal stays empty until the forum is updated and `/craftlink reload` is run on each server.

## Known limitations

- **Delay.** A punishment made by command shows after up to one poll interval, 10 seconds by default. A lifted or changed one that no event reported can take about a minute more.
- **"Lifted" often has no name.** This applies to punishments lifted before this release, and to ones lifted by other plugins or from a server without the module. When it was lifted isn't known for imported ones either.
- **Past deportations are recognised by wording.** One whose reason staff rewrote, or from a Deportation version before 2.0.0 if that worded it differently, shows as a mute, and a mute whose reason staff began with "Deportation: " shows as a deportation. A deportation whose mute couldn't be created doesn't show.
- **An expired or lifted punishment that is later expunged stays on the forum until the next full read.** Only open ones are compared each minute, because comparing all history would be slow. **Read all punishments again** removes it.
- **Some imported punishments show as Expired although staff lifted them early.** LibertyBans doesn't record the difference once the original end date has passed.
- **Unmuting a deported player.** If staff use LibertyBans' `/unmute` on a deported player, or expunge that mute, the forum shows the deportation as lifted or removes it, although the player is still deported. Use `/undeport`.
- **Limited scopes aren't shown.** A LibertyBans punishment that applies to only one server looks the same as one that applies everywhere.
- **One LibertyBans database per forum.** Servers with separate databases would use the same IDs for different punishments. Install the module only on servers that share one.
- **The first import takes time.** At 50 punishments every 2 to 3 seconds, 10,000 take about 8 minutes. The portal fills up from the oldest.
- **Only deportations show beside posts.** Bans, mutes, warnings and kicks don't.
- **A kick stored late can be missed.** The minute check finds late punishments, but kicks are never active. A kick typed as a command is also reported by its event, so this needs a kick made by another plugin, stored after newer punishments were read. A full read finds it.
