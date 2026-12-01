# CraftLink

CraftLink links Minecraft accounts to XenForo forum accounts. A player types `/link` in game, opens the link it gives them, and confirms on the forum. The game servers and the forum then keep in touch through a small API: the forum queues work, and each game server picks it up.

CraftLink is in development. This version covers account linking. Group sync, registration through the game, avatars and server status follow.

**Requires:** XenForo 2.3, and Paper 26.3 with Java 25.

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
   - `api-key`: that server's key.
3. Run `/craftlink reload`, then `/craftlink status` to check the connection.

## Config

| Key | Default | Meaning |
|---|---|---|
| `forum-url` | `https://forum.example.com` | The forum's address |
| `api-key` | empty | This server's API key |
| `poll-interval-seconds` | `10` | How often the server asks the forum for work. Minimum 2. |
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

CraftLink can import the links from the MineSync add-on. This version only covers linking: switching now drops MineSync's group sync, registration through the game, avatars and server status until later CraftLink versions add them. Plan to switch once those are in.

Follow this order:

1. Install CraftLink.
2. *Disable* MineSync. This keeps its data.
3. Run **ACP > Tools > Data maintenance > Import from MineSync**, and fix any members it lists.
4. Replace the old plugin with CraftLink on every game server.
5. Check that linking works.
6. **Don't uninstall MineSync yet.** Uninstalling deletes all its data, and a later CraftLink version imports its group and track mappings too.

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

The plugin depends on `plugin-infrastructure`, which has no licence yet. It needs a GPL-compatible licence and a release version before CraftLink's first public release.

## Licence

Licensed under GPL-3.0. See `LICENSE`.
