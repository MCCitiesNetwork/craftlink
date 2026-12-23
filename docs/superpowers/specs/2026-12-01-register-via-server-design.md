# CraftLink: register through the server

**Status:** agreed design, 2026-12-01
**Piece 3 of 5.** Builds on pieces 1 and 2.

## Goal

A player without a forum account can create one from `/link`, and the new account is linked straight away. A forum can also require every new member to sign up this way, so each forum account belongs to a real Minecraft player.

## How it works

### The link page for visitors who aren't logged in

`craftlink/link/<code>/` checks the code as before: it must exist, be unexpired, and its Minecraft account must not be linked yet. A logged-out visitor then sees "Link Minecraft account **Notch**" with two buttons, on one row:

- **Log in.** Opens the login page, then returns to the link page, where they confirm as in piece 1.
- **Sign up.** Opens `craftlink/link/<code>/register`, which checks the code again, keeps it in the visitor's session, and sends them to the normal registration form.

A logged-in visitor sees the piece 1 confirm page, unchanged.

### Registration

- **When the session holds a code,** the registration form shows one line at the top: "Your Minecraft account **Notch** will be linked to this forum account."
- **Before the account is created,** the code is checked again. If it has expired, been used, or its Minecraft account was linked elsewhere meanwhile, registration stops with the same messages as the link page, and no account is created.
- **After the account is created,** it is linked and the code is used up, in one step. The usual `linked` job goes to the server where `/link` was typed. The code is cleared from the session.
- **This applies to both ways of registering:** the form, and signing up through a connected account (Discord and the like), because both run the same checks.

### Requiring sign-up from the game

A new option, **"New members must sign up from /link"** (`mcnCraftlinkRequireLink`), is off by default. When it's on:

- **The registration form** without a code in the session shows the **How to join** page (`mcn_craftlink_join`) instead of the form: join the server, type /link, open the link. The server address and Discord link on it are options (`mcnCraftlinkServerAddress`, `mcnCraftlinkDiscordUrl`), hidden while empty.
- **Registering without a code is refused,** whether through the form or a connected account. The visitor sees the same **How to join** page, with the reason above the steps when their code has gone bad. Someone already logged in is sent on to the forum. If the forum has registration turned off, they see XenForo's own message instead.
- **Existing members** are unaffected. The option only covers new accounts.

## Types and files (add-on)

- **`LinkRepository::codeProblem`:** the checks the link page, registration and `Linker::redeem` share. It takes a code and the visitor, and returns the problem phrase or nothing.
- **`Pub/Controller/Link`:**
  - visitors who aren't logged in get the choice page (`mcn_craftlink_link_guest`) instead of the login form
  - new `actionRegister`
  - only confirming requires being logged in
- **Extension of `XF\Pub\Controller\RegisterController`:**
  - `assertRegistrationActive`: enforces the option
  - `actionIndex`: passes the pending Minecraft name to the form
  - `setupRegistration` and `setupConnectedRegistration`: check the code
  - `finalizeRegistration`: links the new account
- **A template modification on `register_form`** for the "will be linked" line.
- **The new option** `mcnCraftlinkRequireLink`.

The API and the plugin don't change.

## Testing

`register.spec.js` (browser), with the forum's captcha and registration timer switched off for the run and restored after:

- a logged-out visitor sees both choices
- Sign up shows the "will be linked" line on the form
- completing registration creates the account, links it, uses up the code, and queues one `linked` job for the server that made the code
- a code that expires during sign-up stops registration with no account created
- with the option on, the registration form without a code shows the "type /link" message, and with a code it works

`link_page.spec.js` is updated: a logged-out visitor now picks "Log in" before seeing the login form.

## Known limitations

- **A code is single-use.** If registration fails after the account is created, which can only be an unexpected error, the player types `/link` again and links as a logged-in member.
- **Email confirmation still applies.** A new account that must confirm its email is linked anyway. Its forum groups follow once its user state allows XenForo to grant them.
- **The option doesn't cover accounts admins create** in the ACP. Admins can link those in the user editor.
