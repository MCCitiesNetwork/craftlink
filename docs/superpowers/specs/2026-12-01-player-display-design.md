# CraftLink: Minecraft name and head on the forum

**Status:** agreed design, 2026-12-01
**Piece 4 of 5.** Builds on piece 1.

## Goal

A linked member's Minecraft name and head show beside their posts, on their profile, and in their hover card, so everyone can see who they are in game.

## Decisions (agreed with the user)

- **Display only.** Forum avatars aren't touched.
- **Under posts, on the profile, and in the member hover card.**
- **The image source is an admin option**, defaulting to mc-heads.net.

## How it works

- **One template macro** (`mcn_craftlink_player_macros::player`) draws a small badge, like the user banners: a head image and the Minecraft name, in a bordered box with the style's own border and background colours. If the name is blank, as with an imported link before its first report, it shows "Minecraft account" instead. Unlinked members show nothing.
- **Template modifications place it:**
  - in `message_macros`, after the user banners in the post sidebar (20 px head; centred, or at the left in the narrow phone layout)
  - in `member_view`, after the profile blurb (24 px)
  - in `member_tooltip`, at the top of the blurb area (20 px)
- **Image source:** the new option **Minecraft head images** (`mcnCraftlinkHeadSource`) offers:

| Choice | Address |
|---|---|
| mc-heads.net (default) | `https://mc-heads.net/avatar/{uuid}/{size}` |
| Crafatar | `https://crafatar.com/avatars/{uuid}?size={size}&overlay` |
| Minotar | `https://minotar.net/helm/{uuid}/{size}.png` |
| Custom | The pattern in **Custom head image address** (`mcnCraftlinkHeadCustom`). It may use `{uuid}` (no hyphens), `{uuid_dashed}` and `{size}`. If it's left empty, mc-heads.net is used. |

  A Bedrock player's head comes from mc-heads.net when the option is Crafatar or Minotar. A custom address is used for everyone, since an admin may self-host heads on purpose; the option's text says it should handle Floodgate UUIDs. Floodgate gives Bedrock players a UUID whose first 64 bits are zero and whose last 64 bits are their Xbox ID, and mc-heads.net is the only built-in service that reads it; Crafatar and Minotar know only Java accounts and would show a default skin. A Bedrock player who linked a Java account through Floodgate plays under that account's UUID, so they are treated as a Java player.

  Images are requested at twice the displayed size, for sharp high-density screens. They're drawn with pixelated scaling, so heads stay crisp.
- **Loading:** posts and conversation messages load each poster's `CraftLink` relation with the page's `full` alias (`User.CraftLink`), so a thread doesn't run one query per poster. A profile or hover card loads the link with the member, through a `MemberController::assertViewableUser` extension.

## Files (add-on)

- `Helper/MinecraftHead` (`url(uuid, size)`), and `Link::getHeadUrl($size)` for templates
- the `mcn_craftlink_player_macros` template and `mcn_craftlink.less` (head size and alignment)
- three template modifications, two options, `Post` and `ConversationMessage` extensions that add `User.CraftLink` to the `full` alias, and a `MemberController` extension

## Testing

`display.spec.js` (browser) uses a thread posted by a linked test member:
- the head and name show under the post, on the profile and in the hover card
- an unlinked member shows none
- a blank name shows "Minecraft account"
- switching the option to Crafatar, or to a custom pattern, changes the image address
- screenshots at every width and in dark mode

## Known limitations

- **Visitors' browsers load the heads from the chosen service,** which therefore sees their IP addresses. XenForo's image proxy isn't used for these images.
- **Skin changes show up when the service refreshes its cache,** usually within minutes to an hour.
