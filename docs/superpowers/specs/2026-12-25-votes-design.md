# Votes

**Status:** approved 2026-12-25, with "voted today" for the forum's own vote page added
**Release 3 of 3**, planned as 0.4.0. Release 1 was the [punishments portal](2026-12-23-punishments-portal-design.md) (0.2.0), release 2 [staff actions and appeals](2026-12-24-staff-actions-and-appeals-design.md) (0.3.0).

## Goal

The forum shows who votes for the server on vote sites, and thanks them.

When this release is done:

- A forum's own vote page can show a check mark on each site the member **has voted on today**.
- A **Top voters** page shows the leaders **this month**, **last month** and of **all time**, each in a tab, with player heads.
- A **Top voters** widget shows this month's leaders, for example in the forum's sidebar.
- A linked member's profile shows how many times they voted this month and in total.
- An administrator can give a forum group or a trophy for voting, with XenForo's own promotions and trophies.

**In-game rewards stay with your vote plugin.** Votifier hands each vote to every plugin that listens, so CraftLink works beside the one that gives rewards, and changes nothing about it.

## Background and constraints

Several game servers, no proxy. A vote site sends a vote to the server it was set up with, so any server may receive votes. An old plugin must keep working with a new forum, and the reverse.

NuVotifier's last release, 2.7.3, is from 2021. On 2026-12-25 it started on Paper 26.3 and took a vote sent through its real protocol. No plugin was listening, so whether a CraftLink module can reach its event is the first thing the build must show. What was checked in it:

| Fact | Effect on the design |
|---|---|
| The plugin is called `Votifier`. A maintained fork, VotifierPlus, has its own name and says it provides `Votifier`. | This release is for NuVotifier. The fork may work, but isn't promised. |
| `VotifierEvent` fires on the main thread. | The listener only adds the vote to a list. |
| A vote is a site name, a typed username, the voter's IP address and a time. | There is no player UUID and no vote ID. CraftLink finds the first and makes the second. |
| The time is text, in whatever form the site sends. | The server's own clock is used. |
| A vote is given to listeners once and not stored. | CraftLink must keep it until the forum has it. |

LuckPerms, which CraftLink already needs, can look up a UUID by name for any player who has joined a server that shares its database.

## Approach

A new module listens for votes, finds the player and sends the votes to the forum in batches. The forum counts them.

**Rejected: the forum receives votes from the sites itself.** It would need its own open port or a different setup on each site, and the game servers' reward plugins would still need the votes.

**Rejected: reading a vote plugin's database.** There are many, each with its own tables, and Votifier is what they have in common.

## The module

`craftlink-nuvotifier-<version>.jar`, for `plugins/CraftLink/modules/`. It has no settings. Without Votifier it logs one line and does nothing. `paper-plugin.yml` gains `Votifier` with `load: BEFORE`, `required: false` and `join-classpath: true`. Only the module's binding class names Votifier's types.

For each vote:

1. **The listener** gives it an ID and the time, and adds it to the list. The address is dropped here and is never stored, logged or sent by CraftLink.
2. **The player is looked up**, off the main thread, by the typed name in LuckPerms. Capitals don't matter. If LuckPerms doesn't know the name, the player has never joined, and the vote isn't counted. Otherwise anyone could put any text on a public list by typing it on a vote site. A lookup that fails, for example because the database is down, is tried again later.
3. **The vote is sent** in the next cycle, with up to 49 others.

**Votes survive an outage or a restart.** Votes not yet accepted by the forum are kept in a file in the module's folder. It is written off the main thread, after each change. The list holds 10,000 votes; past that the oldest are dropped, with a warning. A vote older than 30 days is dropped too.

`/craftlink status` gains one line: how many votes are waiting, and when the last one was received.

| Where | What |
|---|---|
| `core`, package `vote` | `VoteRecord`, `VoteQueue` (the list and its file), `VoteReporter` (the step that runs each cycle), `PlayerLookup` (implemented with LuckPerms in the plugin) |
| `core`, `ForumApi` | The call below |
| `modules/nuvotifier` | The listener |

## The API

`POST votes/batch` takes 1 to 50 votes. The handshake's `features` gains `votes`. With a forum that doesn't list it, the module keeps the votes and logs once that the forum needs an update.

- Each vote has `id` (a UUID made by the server), `uuid`, `name`, `site` and `voted_at`.
- `results` has one item per vote, in order: the `id`, and `code`. `code` is null when the vote was counted or was already known, `craftlink_invalid_vote`, `craftlink_invalid_uuid`, or `craftlink_report_failed`. Only the last is worth sending again.
- **Counted once.** The same `id` never counts twice, so a request can safely be repeated.
- **One vote per site per hour.** A second vote by the same player on the same site within an hour isn't counted, and its `code` is null. Sites allow one vote every 12 to 24 hours, so this only stops a vote that reaches two servers.
- A time in the future is set to now.

## On the forum

### Data

| Table | Holds |
|---|---|
| `xf_mcn_craftlink_vote` | Each vote: `id`, UUID, site and time. Deleted after 60 days. |
| `xf_mcn_craftlink_vote_total` | One row per player and month: UUID, month and count. Kept, so all-time totals stay right. |
| `xf_mcn_craftlink_voter` | One row per player: UUID, the last name seen, the total, and the votes in the last 30 days. Updated with each vote, and the 30-day count once an hour. |

The criteria and the profile read the `voter` row, loaded once with the member's link. XenForo can check notice criteria on every page, so they must never count votes themselves.

Votes belong to the Minecraft account, not the forum account. Someone who links later sees their earlier votes, and deleting a forum account keeps the totals. Months follow the forum's default time zone. "Vote" in the code of release 2 means a staff vote on an appeal, so everything here is named `player_vote` where the two could be confused.

### Voted today

The forum this is built for has its own vote page, an XenForo page whose content is a template. It ticks a site when someone opens it, in that browser only. CraftLink gives templates the real answer:

```
{{ $xf.visitor.hasVotedOnCraftLink('MineRank') ? 'is-done' : '' }}
```

- **The name** is the one the vote site sends to Votifier, which often differs from its web address. Capitals don't matter. **ACP > Tools > Data maintenance** lists every site name seen in the last 60 days, and when it last sent a vote.
- **"Today"** starts at midnight in the member's own forum time zone, as the page's check marks do now.
- **Only linked members** get check marks, since the forum can't know who else voted. A guest gets none. This needs no permission: it only tells members about themselves.
- **One query a page**, however many sites it lists.
- The vote page isn't part of CraftLink. The README shows how to use this, and how to refresh the check marks when the member comes back from a vote site.

### Top voters page

At `/votes/`, with a **Top voters** link in the navigation.

- **A Vote button** to the forum's vote page, when its address is set below.
- **Tabs:** This month, Last month, All time. Each lists rank, head, name and count, 50 to a page. A linked player's name links to their forum profile. Players with the same count share a rank.
- **Your own rank** shows above the list for a linked member who has voted in that period.

### Widget and profile

- The **CraftLink top voters** widget shows this month's top players, 5 unless changed, and the same **Vote** button.
- The profile's Minecraft details gain **Votes**: this month and in total. It shows only when the member has voted.

### Groups and trophies

XenForo's user criteria gain two choices, after the ones about messages: **has voted at least X times in the last 30 days** and **has voted at least X times in total**. They work in group promotions, trophies and notices. For example, a promotion can give a "Voter" group to everyone with 10 votes in 30 days. XenForo checks each hour, but only members who were active on the forum in the last two. So a new voter gets the group while they are around, and someone who stops voting keeps it until they next visit.

### Options and permissions

| Setting | At first | Does |
|---|---|---|
| **Vote page** (option) | empty | The address the **Vote** buttons go to |
| **View votes** (permission) | everyone, guests included | Shows the page, widget and profile counts |

The navigation link shows only once there are votes, so forums that don't use this see nothing new.

**Reset:** a button in **ACP > Tools > Data maintenance** deletes all votes and totals, for use after testing.

## Privacy

- The voter's IP address never leaves Votifier. NuVotifier itself writes it to the server log unless its `debug` setting is `false`; the README says so.
- The page lists Minecraft names of players who may have no forum account. Take **View votes** from guests to hide it.

## Conventions

The playbook skills `modules`, `threading`, `localisation`, `testing` and `release` apply.

## Testing

Test-first, in the same kinds as before:

- **`core`:** the queue across restarts, a damaged file, the size and age limits; unknown names, a failing lookup; an outage part-way through a batch; an older forum. No address appears in a record, the file or a log line.
- **Module:** the listener with NuVotifier's real classes.
- **Contract:** samples for the call, tested by both halves.
- **PHPUnit:** repeats, the one-hour rule, two servers at once, months at a time zone's edge, shared ranks, voted today (another player's vote, yesterday's, time zones, capitals, guests, unlinked members, one query), totals after old votes are deleted, both criteria, permissions, reset.
- **Playwright:** the page and its tabs, widget, profile, options and a promotion set up in the ACP. Layout at 390, 1280, 1600, 1920 and 2560 wide, at full width, and in dark mode.
- **Upgrade** from 0.3.0, clean install, and uninstall with nothing left behind.
- **On live test servers:** NuVotifier 2.7.3 on Paper 26.3, with votes sent through Votifier's real protocol, the forum stopped and started, and a server restarted with votes waiting.

## Documentation and release

- `README.md`: the module, check marks on a vote page, the permission, the privacy note, an example promotion. `contract/v1/README.md`: the call. `CLAUDE.md`: the new module.
- A release now has **five files**: the add-on zip, the plugin jar and three module jars. CI's check that the release jars exist and the release rule in `CLAUDE.md` gain the new one.
- **Update order:** the forum first, then the servers. The other order also works: the module keeps the votes until the forum is updated and `/craftlink reload` is run.

## Known limitations

- **VotifierPlus is untested.** Its GitHub releases have no jar to try.

- **Past votes aren't imported.** Counting starts when the module is installed.
- **A mistyped name isn't counted,** nor is one that has never joined.
- **Bedrock players** who type their name without Floodgate's prefix aren't recognised.
- **Anyone can vote in someone else's name.** Vote sites don't check it.
- **A name that changed hands** counts for whoever LuckPerms last saw using it.
- **A check mark doesn't mean you can't vote again, or that you can.** It clears at midnight, while a site may count 24 hours from the last vote.
- **A check mark takes a moment.** The vote reaches the forum with the server's next poll, 10 seconds by default, once the site has sent it.
- **A site that doesn't send votes through Votifier** never gets a check mark.
- **Don't use the same forum group** for a promotion and a CraftLink group mapping. Group sync takes away groups it manages.
- **A crash** can lose a vote that arrived in the moment before the file was written.
