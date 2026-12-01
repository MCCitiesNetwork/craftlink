# CraftLink

CraftLink links Minecraft accounts to XenForo forum accounts. A player types `/link` in game, opens the link it gives them, and confirms on the forum. The game server and the forum then keep in touch through a small API: the forum queues work, and each game server picks it up.

CraftLink is in development. This first version covers account linking. Group sync, registration through the game, avatars and server status follow.

## Layout

| Folder | Holds |
|---|---|
| `plugin/` | The Paper plugin (Java, Gradle) |
| `xenforo/` | The XenForo 2.3 add-on |
| `contract/` | The API both halves follow, with a sample of every request and response |

## Licence

Licensed under GPL-3.0. See `LICENSE`.
