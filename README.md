# CraftLink

CraftLink links Minecraft accounts to XenForo forum accounts. A player types `/link` in game, opens the link it gives them, and confirms on the forum. The game servers and the forum then keep in touch through a small API: the forum queues work, and each game server picks it up.

CraftLink covers account linking, group sync, signing up from the game, members' Minecraft names and heads, a server status widget, a punishments portal for LibertyBans and Deportation, punishment appeals, and votes from vote sites.

**Requires:** XenForo 2.3, and Paper 26.3 with Java 25 and [LuckPerms](https://luckperms.net) 5.5.

## Install

### The forum

1. Install the add-on from `craftlink-<version>.zip` in **ACP > Add-ons > Install/upgrade from archive**.
2. Create an API key for each game server in **ACP > Setup > API keys**:
   - **Key type:** Guest key.
   - **Scopes:** only **CraftLink game server** (`craftlink:server`).
   - **Title:** the server's name, such as "Survival". The plugin shows it in `/craftlink status`.
3. Check the options in **ACP > Setup > Options > CraftLink**: how long a link stays valid, and whether members may unlink.

Members need the **Can link a Minecraft account** permission, which registered members get on install.

### Each game server

1. Put `craftlink-paper-<version>.jar` in the server's `plugins` folder and start the server once.
2. In `plugins/CraftLink/config.yml`, set:
   - `forum-url`: the forum's address, without a trailing slash.
   - `api-key`: that server's key. Never copy one server's key to another: servers sharing a key get each other's jobs. If they do, the console, `/craftlink status` and the forum's error log say so.
3. Run `/craftlink reload`, then `/craftlink status` to check the connection.

## Signing up from the game

A player without a forum account can create one from `/link`: the link page offers **Log in** or **Sign up**, and an account made through **Sign up** is linked straight away. Turn on **New members must sign up from /link** in the CraftLink options to make this the only way to register, so every new forum account belongs to a Minecraft player. **Register** then opens a **How to join** page with the steps. Fill in **Minecraft server address** and **Discord link** in the same options to show them on it.

## Minecraft names and heads

Linked members' Minecraft name and head show beside their posts, on their profile and in their hover card. Choose where the head images come from in the CraftLink options: mc-heads.net (the default), Crafatar, Minotar, or your own address pattern using `{uuid}`, `{uuid_dashed}` and `{size}`. Visitors' browsers load the images from that service. Bedrock players who play through Geyser and Floodgate get their head from mc-heads.net if you chose Crafatar or Minotar, because those only know Java accounts. A custom address is used for them too, so it should handle their Floodgate UUIDs. Forum avatars aren't changed.

## Minecraft names in Advanced Forms

With the [OzzModz] Advanced Forms add-on, a form can fill in the member's Minecraft name. Give the form a **single-line text** question and put `{minecraft_name}` in its **Default answer**. Linked members see their name and can't change it. Guests and members who haven't linked get an empty box to type in. Other question types don't fill in tags.

## Server status widget

Add the **CraftLink server status** widget in **ACP > Appearance > Widgets**, for example to the forum list sidebar. It lists each game server by its API key's title, with a green dot and "players / limit" while it reports, or "Offline" when it hasn't reported for a minute, plus the total players online. Servers report when their player counts change, and at least every 30 seconds, so the forum never connects to them. Delete or revoke a server's key to remove it from the widget.

## Group sync

Linked members' forum groups follow their LuckPerms groups.

1. In **ACP > Groups & permissions > CraftLink group sync**, add a mapping for each LuckPerms group or track that should give forum groups. For example, map the group `vip` to your "VIP" forum group, or the track `staff` to a "Staff" forum group. A player is on a track when they hold any group on it.
2. Linked members who hold a mapped group or track get its forum groups as secondary groups. Members who don't, lose them. **Forum groups a mapping uses are managed by CraftLink:** adding one by hand is undone on the next sync. Forum groups no mapping uses, and members' primary groups, are never touched.

The servers report a player's groups when they join, when their groups change in LuckPerms (even while offline), and right after they link. Editing a mapping re-applies everyone's forum groups straight away. To fix one member's groups, the member can press **Resync groups** on their Minecraft account page (once a minute), and anyone who can edit the member can use **Resync groups** in the moderator tools on their profile. After a change LuckPerms doesn't report per player, such as changing a group's parents, use **Resync all linked players** on the same page. A game server works through it 50 players at a time, about 70 requests a minute, so 10,000 players take about 10 minutes. If a rate limit in front of the forum is tighter than that, let the game servers through it.

Only groups that apply on every server count. Groups given only on one server or world are ignored.

## Punishments

CraftLink can show [LibertyBans](https://github.com/A248/LibertyBans) punishments on the forum: bans, mutes, warnings and kicks. With the Deportation plugin, it shows deportations too. Staff you choose can also lift and change them there, and players can appeal. Giving punishments stays in game.

### Set it up

1. Update or install the add-on on the forum first.
2. Put the modules you need in `plugins/CraftLink/modules/` on each game server, then restart it:
   - `craftlink-libertybans-<version>.jar` for LibertyBans. Tested with LibertyBans 1.2.0-M1.
   - `craftlink-deportation-<version>.jar` for Deportation. It needs the LibertyBans module too. Tested with Deportation 2.3.0. With 2.2.2, deportations are shown but can't be lifted or changed from the forum.
3. Run `/craftlink status`. It says whether this server is the one syncing punishments. One server at a time does, and another takes over within about 90 seconds if it stops.

All game servers of one forum must share one LibertyBans database. Install the same modules on every server.

If you updated the forum after the game servers, run `/craftlink reload` on each server.

When you update CraftLink, delete the old module jars first. "Duplicate module name" in the server log means an old one is still there.

### Who sees what

| Permission | On install | Lets someone |
|---|---|---|
| **View punishments** | moderators who can view warnings | open the portal, and any player's page |
| **View who gave punishments** | moderators who can view warnings | see which staff member gave or lifted a punishment |
| **View Deported notices** | everyone, guests included | see "Deported" beside a deported member's posts, on their profile and in their hover card |

- **Your own punishments:** linked members see theirs in the **Punishments** tab on their profile, without staff names.
- **To make the portal public,** give **View punishments** to the Registered or Unregistered group.
- **To hide the Deported notice from a group,** take **View Deported notices** away from it.

### Lift and change punishments

Nobody can do this until you give them the permission, administrators included. They are under **CraftLink moderator permissions**:

| Permission | Lets someone |
|---|---|
| **Lift punishments** | end a punishment early |
| **Change punishment reasons** | give a new reason |
| **Change when punishments end** | make a punishment shorter, longer or permanent |

Each needs **View punishments** too. Nobody can act on their own punishments.

A game server carries out the action, usually within a few seconds; until then the punishment says **Pending**. If something goes wrong, the staff member gets an alert. The **Log** tab in the portal shows every action, who asked for it and how it went.

- **Before you start,** set `synchronization.mode` to `ANSI_SQL` in LibertyBans' config on every server, so that they all hear of a lifted ban or mute.
- **Ask these staff to use two-step verification.** Someone who takes over their forum account could lift bans.
- **To keep a server from doing this,** set `refuse-forum-actions: true` in its `config.yml`. Another server with the same LibertyBans database can still do it, so set it on all of them to turn it off completely.

### Appeals

Players can appeal their active punishments on the forum. Staff answer, vote, and then accept or deny. Accepting either lifts the punishment or changes it, for example to an earlier end.

Set it up in this order:

1. Give staff **Handle appeals**. To accept an appeal, they also need one of the three permissions above.
2. If you use the [OzzModz] Advanced Forms add-on, make a form with your questions, or use one you have. Choose it as **Appeal form** in the CraftLink options. CraftLink uses only its questions. The form's own threads, messages and emails aren't sent, and you can turn the form off so people can't use it directly. Without a form, players get one text box.
3. Turn on **Punishment appeals** in the same options. **Days before appealing again** is how long a player waits after a decision, 14 at first.
4. Remove your old "appeal at…" lines from LibertyBans' ban layout. For bans on an address, you could add "Banned by name? Join again for an appeal code."
5. Add `/link` to `allowed-commands` in Deportation's config if you installed Deportation before 2.3.0, so deported players can link.

**Banned players** see the forum's address and a code when they try to join. On the forum they enter the code, log in or sign up, and appeal. A code works once, for 30 minutes. Players who are already linked just log in.

**Linked players** find an **Appeals** link in their account menu when they have a punishment to appeal. Their own punishments on the Punishments page have an **Appeal** button too.

**Votes** only guide staff. Whoever accepts or denies decides, and the player never sees the votes.

**A Discord bot** can list appeals and pass on staff votes. If you allow it, staff can also reply, accept and deny through it. See [docs/bot-api.md](docs/bot-api.md).

Some players can't appeal this way: those banned from the forum itself, those banned only by address, and everyone on servers in offline mode. Give them another way to reach you.

### Privacy

- IP addresses never leave the game server. A punishment on an address alone isn't sent. One on a player and their address is sent as the player's only.
- Reasons show exactly as staff typed them. Don't put addresses or private details in a reason.
- An appeal can be read only by the forum account that made it and by staff with **Handle appeals**.
- Ban screens, with their codes, are written to the server log. Don't share a log that is less than 30 minutes old.

### Good to know

- End a deportation with `/undeport`. After a LibertyBans `/unmute`, the forum shows it as lifted although the player is still deported, and it can't be lifted or appealed there any more.
- To send every punishment again, for example after deleting old ones from LibertyBans, use **ACP > Tools > Data maintenance > CraftLink punishments > Read all punishments again**.

## Votes

With [NuVotifier](https://github.com/NuVotifier/NuVotifier), CraftLink counts players' votes from vote sites and shows the top voters on the forum. Rewards in game stay with your voting plugin.

### Set it up

1. Put `craftlink-nuvotifier-<version>.jar` in `plugins/CraftLink/modules/` on each game server that receives votes, then restart it. Tested with NuVotifier 2.7.3.
2. Set `debug: false` in NuVotifier's `config.yml`. Otherwise NuVotifier writes voters' IP addresses to the server log. CraftLink never sends or stores them.
3. In **ACP > Setup > Options > CraftLink**, put the address of your page with the vote links in **Vote page**. **Vote** buttons then go there.
4. Vote once on each site. **ACP > Tools > Data maintenance > CraftLink votes** shows the name each site sends. **Delete all votes** there clears your tests.

A vote sent to several servers counts once. Votes wait on the game server while the forum can't be reached. A vote for a name that LuckPerms has never seen on your servers isn't counted.

### Where votes show

- **Top voters**, in the navigation once there are votes: this month, last month and all time. It includes players without a forum account.
- **The CraftLink top voters widget:** add it in **ACP > Appearance > Widgets**.
- **Profiles** of linked members who have voted.

The **View votes** permission covers all three. Everyone who can view the forum has it at first.

**Reward voters on the forum** with a user group promotion or a trophy: choose **User has voted at least X times in the last 30 days**, or **in total**.

### Check marks on your vote page

On a XenForo page or in any template, `$xf.visitor.hasVotedOnCraftLink('Site name')` tells whether the visitor has voted on that site today. Use the name from **CraftLink votes**; capitals don't matter. "Today" starts at midnight in the member's time zone. Only linked members get check marks.

```html
<a href="https://vote-site.example/your-server" target="_blank" rel="noopener"
	class="voteSite {{ $xf.visitor.hasVotedOnCraftLink('vote-site.example') ? 'is-done' : '' }}">Vote Site</a>

<script>
	// Updates the check marks when the member comes back from a vote site. A vote takes a few seconds to arrive.
	(function ()
	{
		function update()
		{
			fetch(location.href).then(function (reply) { return reply.text(); }).then(function (html)
			{
				var fresh = new DOMParser().parseFromString(html, 'text/html').querySelectorAll('.voteSite');
				document.querySelectorAll('.voteSite').forEach(function (site, i)
				{
					site.classList.toggle('is-done', !!fresh[i] && fresh[i].classList.contains('is-done'));
				});
			}).catch(function () {});
		}
		document.addEventListener('visibilitychange', function ()
		{
			if (!document.hidden) { update(); setTimeout(update, 15000); }
		});
	})();
</script>
```

## Config

| Key | Default | Meaning |
|---|---|---|
| `forum-url` | `https://forum.example.com` | The forum's address |
| `api-key` | empty | This server's API key |
| `poll-interval-seconds` | `10` | How often the server asks the forum for work. Minimum 2. |
| `link-request-limit` | `8` | How many `/link` requests may wait on the forum at once. Others wait their turn, up to 10 seconds. |
| `refuse-forum-actions` | `false` | `true` stops this server from lifting and changing punishments for forum staff |
| `on-link.commands` | none | Console commands run on this server when a player links here. Placeholders: `<player>`, `<uuid>`, `<forum_user>`. |

Player messages are in `plugins/CraftLink/messages.yml`. After an upgrade, `plugins/CraftLink/defaults/` holds the shipped files, so you can compare them with yours.

## Commands and permissions

| Command | Permission | Default | Does |
|---|---|---|---|
| `/link` | `craftlink.command.link` | everyone | Gives the player a link to finish linking on the forum |
| `/craftlink status` | `craftlink.command.status` | op | Shows the forum connection |
| `/craftlink reload` | `craftlink.command.reload` | op | Reloads config and messages, and reconnects |

Other plugins can listen for `PlayerLinkedEvent` and `PlayerUnlinkedEvent`. Each fires on the one server that handled the change.

## Moving from MineSync

CraftLink can import the links and the group and track mappings from the MineSync add-on. CraftLink shows Minecraft heads beside members but never changes their forum avatars.

Follow this order:

1. Install CraftLink.
2. *Disable* MineSync. This keeps its data.
3. Run **ACP > Tools > Data maintenance > Import from MineSync**, and fix any members it lists.
4. Replace the old plugin with CraftLink on every game server.
5. Check that linking works.
6. **Don't uninstall MineSync until you're happy with the import.** Uninstalling deletes all its data, so the import can't run again after that.

The import only reads MineSync's data, and can run as many times as you like.

## Layout

| Folder | Holds |
|---|---|
| `plugin/` | The Paper plugin (Java, Gradle) |
| `xenforo/` | The XenForo add-on |
| `contract/` | The API both halves follow, with a sample of every request and response |

## Development

- **Plugin:** in `plugin/`, run `./gradlew build` for everything including Checkstyle, or `./gradlew test` for the tests only.
- **Add-on:** `python3 xenforo/build.py` checks the add-on and builds the zip. The browser and API tests in `xenforo/dev/e2e/` run against a local test forum; see `CLAUDE.md`.
- **Contract:** `python3 contract/check.py` checks the samples.

## Licence

Licensed under GPL-3.0. See `LICENSE`.
