# Staff actions and appeals

**Status:** approved 2026-12-24, with a cooldown between appeals and accepting by adjusting added; appeal forms and staff votes added the same day
**Release 2 of 3**, planned as 0.3.0, with a small Deportation 2.3.0 before it. Release 1 was the [punishments portal](2026-12-23-punishments-portal-design.md) (0.2.0). Release 3 is votes through NuVotifier.

## Goal

Staff can act on a punishment from the forum, and a punished player can appeal it there.

When this release is done:

- Staff with permission can **lift** a punishment, or **change** its reason or when it ends, from the punishments pages. A game server carries it out, usually within about 10 seconds.
- A punished player can **appeal** an active punishment, talk to staff about it in private, and see the decision.
- A banned player who never linked gets a short code on the ban screen, and can use it to link and appeal.
- Every action taken on the forum is logged with the forum account that took it.

New punishments are still given only in game.

## Background and constraints

Several game servers share one LibertyBans database and one Deportation database. There is no proxy. The live servers run LibertyBans 1.2.0-M1 and Deportation 2.2.2. All of this was read in the source, and none of it has been tried on a server yet.

| Fact | Effect on the design |
|---|---|
| Lifting through LibertyBans' API succeeds only while the punishment is active, and only once. | Two servers can't both lift it. |
| Editing through the API also succeeds on a lifted punishment, and enforces it again: an online player with a lifted ban is kicked. | The server checks that a punishment is active before it changes it. |
| API calls fire no LibertyBans events and record no name. LibertyBans' own staff notice would show the literal text `%UNOPERATOR%`. | The forum's log is the only record of who acted. LibertyBans' notice stays off. |
| A reason holds 256 characters. LibertyBans fills in `%NAME%` patterns inside it. | Reasons typed on the forum are checked first. |
| Another server can go on blocking chat after a mute is lifted, until its copy refreshes (20 seconds by default). LibertyBans tells other servers only when `synchronization.mode` in `sql.yml` is `ANSI_SQL`, and the default is `NONE`. | The README asks for `ANSI_SQL`, and promises "usually within seconds" for mutes. A lifted ban works at the next login everywhere. |
| Undoing a deportation's mute leaves the player deported. Deportation 2.2.2 lets other plugins only read. | Deportation 2.3.0 adds calls to lift and change. |
| Jobs in CraftLink's queue are tried up to 10 times. An older plugin takes a job type it doesn't know and fails it, again and again. | A server says which job types it can do, and actions get a final answer. |
| XenForo gives an account that is waiting for email confirmation or approval only a guest's permissions. | Such a player couldn't write in a direct message or a forum thread. Appeals need their own pages. |
| LibertyBans sets the ban screen in an ordinary login event, on a thread that may wait. | CraftLink can add lines to it. The kick at the moment of the ban isn't a login, so it can't carry a code. |

## Approach

**Actions** travel through the job queue that link and resync jobs already use. The forum also keeps a permanent record of each action, which is both the log and what shows as **Pending**.

**Appeals** are the forum's own small pages: a list of plain-text messages between one player and the staff.

**Rejected for appeals:**
- **Direct messages.** A player who has just signed up may not be able to reply. Staff who join later can't see earlier ones.
- **A thread in a private forum.** Guests would need posting rights in it, and one wrong permission would make appeals public.
- **The report centre.** The player can't take part.
- **Advanced Forms on its own.** It can't tie an answer to a punishment, and has no conversation. CraftLink uses its questions instead, and keeps the appeal itself.
- **A question editor in CraftLink.** Owners would have two form editors to learn.

**Rejected for actions:** the forum running console commands on a server. The answer is only text, and a typed reason would become part of a command.

## Staff actions

### What staff see

Each row on the portal, the player page and the profile tab has free space beside its state. For an active punishment it holds **Lift** and **Change**, each only for those allowed to use it.

- **Lift** opens a small box that names the player and punishment, with one button.
- **Change** opens a box with the **Reason** and **Ends** (Permanent, or a date and time). It shows only the fields that person may change.

After that, the row says **Pending** in place of the buttons until a server answers. Only one action per punishment can be pending.

| Answer | Row | Told to the staff member |
|---|---|---|
| Done | The new state, reason or end | Nothing |
| Done, but something was left over, such as a player still in the deported group, or a mute with the old text | The new state | An alert that says what |
| Already lifted, or already as asked | The true state | Nothing; the log says so |
| Refused | As before, with the buttons back | An alert with the reason |
| No answer within 15 minutes | As before, with the buttons back | An alert: **Not confirmed**, so check the punishment before trying again |

If no server that can do the action has reported in the last minute, the forum says so at once and queues nothing. A page doesn't refresh by itself.

Nobody can lift or change a punishment of their own linked Minecraft account, or decide their own appeal, whatever their permissions. So staff who can act on punishments or appeals can't unlink their account while it has an active punishment.

### Log

**Punishments** gets a **Log** tab for those who may see who gave punishments. Newest first, each line shows the player, the punishment, what was asked, the old and new values, who asked, when, and the answer. It is never cleaned up. It keeps its own copy of the punishment, so it still reads correctly after LibertyBans expunges one.

### Rules for a new reason or end

The forum checks these first, and the server checks them again:

- The reason isn't empty, has no line breaks and no `%NAME%` pattern, and is at most 256 characters, or 173 for a deportation, because Deportation adds up to 83 of its own to the mute.
- A mute's reason can't start with `Deportation: `, because it would be taken for a deportation for good.
- The end is permanent or in the future. To end a punishment now, lift it.

### Who lifted it

A forum lift is credited to the forum account, by name, with a link to its profile. It shows under the same permission as other staff names. If the server finds the punishment already lifted, nobody is credited, because someone may have done it in game.

### On the game server

One server takes the action and answers once. It works from the punishment as it is now in LibertyBans, not as the forum last saw it.

1. **Find it among the active punishments.** If it isn't there, the answer is `already_lifted`, or `refused` with `expired` or `not_found`.
2. **For a change, compare.** The action carries the values staff saw for each field they changed. If the field already has the new value, that counts as done, though a deportation is still sent on, so that Deportation can repair a mute left with the old text. If it has neither the old nor the new one, the answer is `refused` with `changed_since`.
3. **Do it.** Lift by ID and type, or set the exact new reason and end. Never "add 7 days", which a repeat would add twice.
4. **When the answer is unclear** (an error, or nothing within 5 seconds), read the punishment again and report what is true. If LibertyBans still doesn't answer, report nothing. The job comes back when its 60 seconds run out, until the 15 minutes are over.

If the server is shutting down, it stops waiting and reports nothing.

**Deportations** go through Deportation 2.3.0, which is given the mute's ID so that an old page can't act on a newer deportation. It gets 15 seconds instead of 5, because it may wait behind the player's other changes.

- **After a lift** that Deportation answers with `DONE`, `NOT_DEPORTED` or `OTHER_DEPORTATION`, the server also checks that mute, and ends it through LibertyBans if it is still active. This covers a mute that Deportation couldn't end, and one that staff only worded like a deportation. The lift counts as done when neither is left.
- **After `FAILED` or `MUTE_UNKNOWN`**, it never touches the mute, because the player may still be deported, and the forum would show them as free. It reads the state again and reports what is true.
- **After no answer**, it leaves the mute alone and reports nothing, so the job comes back. If the lift did work, the next try finds that, ends a mute that was left, and answers `already_lifted`. Nobody is credited then.
- **Actions start only in the first 15 seconds** after they are claimed. One can take 35, and its answer counts only within the 60.

**A mute that turns out to be a deportation** is refused by a server that can't lift deportations. The check uses both the wording and Deportation's own answer.

### Turning it off on a server

`config.yml` gains `refuse-forum-actions: false`. When it is `true`, that server takes no actions. The servers share one database, so another server can still carry them out, and the change applies everywhere. **To block forum actions completely, set it on every server.** `/craftlink reload` applies it.

This is in the main config, not in a file of the module's own as first proposed, so there is one file to edit and reload.

### Deportation 2.3.0

A small release of the Deportation plugin, published first because CraftLink builds against it. Its own repo has the details. The API below was worked out with the session working on it, and is final only once 2.3.0 is approved there. It adds a second service beside the unchanged `DeportationApi`:

```java
public interface DeportationActions {
    int MAX_REASON_LENGTH = 173;
    CompletableFuture<ActionResult> lift(UUID player, long muteId, ActionOperator operator);
    CompletableFuture<ActionResult> change(UUID player, long muteId, DeportationChange change, ActionOperator operator);
}
public record DeportationChange(@Nullable String reason, @Nullable Release release) {} // null: leave as it is
public record Release(@Nullable Instant at) {}                                         // null: permanent
public record ActionOperator(String name, @Nullable UUID minecraftId) {}
public record ActionResult(Outcome outcome, Set<Warning> warnings) {}
```

| Outcome | Means | Forum answer |
|---|---|---|
| `DONE` | Done, perhaps with a warning: `MUTE_NOT_ENDED`, `GROUP_NOT_REMOVED` or `MUTE_NOT_UPDATED` | `done` |
| `NOT_DEPORTED` | No deportation, or one that has just run out | `already_lifted` or `done` for a lift, by what the mute check finds; `refused` for a change |
| `OTHER_DEPORTATION` | The current deportation has another mute | The same |
| `MUTE_UNKNOWN` | There is a deportation, but no mute is stored for it, so this mute may be its own | `refused`. The mute is never touched. |
| `MUTE_NOT_ACTIVE` | A change only: someone ended the mute in game | `refused` |
| `RELEASE_PASSED` | The new end isn't in the future | `refused` |
| `FAILED` | Not done, or not confirmed | What reading the state again shows |

An outcome or warning that CraftLink doesn't know, from a later version, is treated like `FAILED` or shown as a general warning.

- **`lift`** does what `/undeport` does, and tries to end the mute even when its reason can't be updated. Today a long reason can leave a released player muted.
- **`change`** alters the reason, the release date or both in one step, on the deportation and its mute. Unlike running `/deport` again, it doesn't run `deport-commands`, change the player's group, or create a deportation or a mute. Sending the same change again is safe, and repairs a mute that wasn't updated.
- **Both check the mute's ID as they write,** so a release or new deportation on another server at the same moment isn't overwritten.
- **Operator:** the staff member's linked Minecraft account. Without one, Deportation's own history says the console, and the server log has the forum name. Storing the name would need a new database version, and 2.2.2 servers refuse to start on one.
- **The answer comes** without needing the server's main thread, so a server that is stopping can't lock up on it. No answer means "not known".
- **2.2.2 and 2.3.0 servers can share the database** while they are updated.
- **Long reasons given in game:** 2.3.0 shortens a reason over 173 characters in the mute's text, to its first 172 (or 171, so as not to split a character) and "…". `DeportationApi` keeps the whole reason, but a server that learns of a past deportation only from the mute sees the short one. The forum then keeps the whole reason it already has, and the check for changed values treats the two as the same.
- **After `DONE`,** `DeportationApi` on that server already shows the result.
- **`/link`** joins the default `allowed-commands`. Existing servers keep their own list, so the owner adds it there.

**The player is told about a change.** Deportation's message goes out on whichever server they are on, and LibertyBans sends its mute message again. In 2.3.0 the first gets its own text, "your deportation was changed", instead of "you have been deported". A server still on 2.2.2 sends the old text.

With Deportation 2.2.2, CraftLink shows deportations as it does now, and that server doesn't offer to lift or change them.

## Appeals

### Turning them on

The option **Punishment appeals** is **off** after the update, so that no one appeals before staff are ready to answer. While it is off, there are no Appeal buttons, codes or ban screen lines. Existing appeals stay readable.

A second option, **Days before appealing again**, is 14 by default. 0 means at once.

A third option, **Appeal form**, names a form from Advanced Forms. It is empty by default, and is there only while Advanced Forms is on.

### The appeal form

- **Any existing form can be picked,** also one that is turned off in Advanced Forms. One form serves every punishment type.
- **CraftLink uses the form's questions and nothing else:** their text, order, choices, required answers, limits, and follow-up questions. The form's own posting, messages, email, cooldown, criteria, price and permissions are ignored, so an appeal never leaves CraftLink. Only CraftLink's rules decide who may appeal.
- **The form's own address is not changed.** It goes on posting where it did until the owner turns the form off.
- **Four question types have no meaning here:** forum, thread prefix, and the two for prices. A form with one can't be picked, and the option names the question. If one is added later, it is left out.
- **Answers are copied into the appeal** as text, each with its question as it was worded then. Editing or deleting the form doesn't change old appeals. Headings and questions that weren't shown are left out.
- **Answers are checked on the forum,** with Advanced Forms' own rules, also for follow-up questions. A follow-up question that wasn't due is ignored, whatever was sent.
- **Without a form,** because none is picked, it was deleted, it has no questions, or Advanced Forms is off, the box has one text field.
- **Files** can be added when the form has an upload question. The forum's own limits on type and size apply. Only the player and staff who may read the appeal can open them. Replies take no files.

### What a player can do

- **Appeal button.** On their own active punishments, in the profile's Punishments tab and on the new **Appeals** page. It opens the appeal form, with the punishment above it. Any active punishment can be appealed: a ban, mute, warning or deportation.
- **Appeal page.** The punishment's row at the top, the messages under it, and a reply box. Messages are plain text, up to 2,000 characters, at most one every 30 seconds.
- **Appealing again.** Once an appeal is decided, the player can read it but not write. If the punishment is still active, they can appeal it again after the cooldown, counted from the decision. Until then, the button's place says **Appeal again from** and the date. Each appeal is separate, and only one per punishment can be open. The cooldown belongs to the punishment, so another forum account linked to the same Minecraft account waits too.

The **Appeals** page (`appeals/`) is the address on the ban screen. It lists the player's own active punishments and their appeals. A visitor who isn't linked sees the box for the code. A new ban can take a moment to reach the forum, so someone who came from a ban screen and has nothing listed yet is told to try again in a minute. It works for an account waiting for email confirmation or approval, and on a forum that guests can't view.

### What staff do

- **Appeals tab** beside the punishment types, with **Open**, **Accepted** and **Denied**, each with the player's head, name, punishment, date and whether an answer is due. Those waiting for staff come first.
- **A count in the staff bar**, like Reports, of open appeals whose last message is the player's.
- **On the appeal page:** a reply box, with **Accept** and **Deny** on the punishment's row, each with an optional last message. There is no separate **Lift** or **Change** there, because using one would leave the appeal unanswered.

- **Staff votes:** under the punishment, **For** and **Against**, each with its count and who chose it. Everyone who may handle the appeal has one vote. They can change it or take it back until the appeal is decided, and the votes stay readable afterwards. The lists show the counts. Votes only guide whoever presses **Accept** or **Deny**, which work whatever the count. The player never sees them or hears of them. Staff who may not see staff names see only the counts.

**Accept** asks what to do with the punishment:

- **Lift it**, for those who may lift.
- **Reduce or change it:** a new reason, a new end or both, with the same fields, permissions and rules as **Change** on a row. At least one must differ from now.

Someone who may do neither doesn't see Accept. The choice goes to a game server as a staff action. The appeal stays open, marked **Pending**, until a server confirms. Then it is accepted, and the player is told the outcome: lifted, or the new end or reason. If the action is refused or not confirmed, the appeal stays open.

**Deny** closes it at once. Staff can **reopen** a denied appeal while the punishment is active and no newer appeal is open.

**Earlier appeals** of the same punishment are linked on the appeal page, each with its date and result, so staff see what was already said. The player sees only their own.

**When the punishment ends by itself** or is lifted in game, an open appeal shows as **Ended** and leaves the staff count. This is worked out when shown, like a punishment's state.

### Who sees an appeal

- **The player:** the forum account that made it, and no other. If the Minecraft account later moves to another forum account, that one can't read it.
- **Staff:** everyone with **Handle appeals**, checked on each visit, so new staff see older appeals and former staff lose them at once.
- **Staff names:** the player sees "Staff" beside their messages, unless they may see who gave punishments.

### Telling people

- **The player** gets a forum alert for each staff reply and for the decision. They also get an email if their address is confirmed, with a link that stops emails about that appeal.
- **Staff** use the count. Those who have already replied also get an alert when the player answers. A new appeal doesn't alert everyone.

## The code on the ban screen

When a banned player tries to join, CraftLink adds two lines under LibertyBans' own text:

> To appeal, go to forum.example.com/appeals
> and enter the code **KXWT-4H7R**

A player who is already linked sees only the address and "log in".

### When it shows

The LibertyBans module acts after LibertyBans has refused the login, and only when all of these are true:

- An active ban that applies on this server was given to **this** player. For a ban on an address, or on someone else who shares it, the screen is left as it is. Otherwise a sibling could appeal, or read, a ban that isn't theirs.
- The server runs in online mode, so the player really is who they say. Bedrock players through Floodgate count.
- Appeals are on, and the forum answered. While they are off, a server asks again only every 5 minutes.

The lookup and the forum together get **3 seconds**. After that, or on any error, the player sees the normal ban screen. At most four of these run at once on a server, answers are kept for 30 seconds, and nothing is asked while the forum is known to be unreachable. This keeps repeated joining from loading the server. It matters most for Bedrock players, whose logins share a thread with other players' connections.

### The code

- **Eight characters** from `BCDFGHJKMNPQRTVWXY3479`, which has no look-alikes and can't spell words. Small letters, spaces and a missing hyphen are accepted.
- **Lasts 30 minutes,** and joining again shows the same code with a fresh 30 minutes. It works once.
- **Wrong codes are limited** to 8 in 5 minutes and 16 in 30 minutes for each address, counting an IPv6 /64 as one. With 100 codes in use, even 1,000 addresses guessing for an hour have about a 1 in 17,000 chance of finding any code. These are counted apart from failed logins, so a mistyped code never blocks logging in.

### After entering it

The forum swaps the short code for a normal `/link` code that lasts an hour, and the existing link page takes over: it names the Minecraft account, and offers **Log in** or **Sign up**. Short codes are never accepted by the `/link` address, which doesn't limit guesses.

After linking, the player lands on **Appeals**, with their ban and its Appeal button. It is an ordinary link, so on-link commands and group sync run as they do for `/link`.

**If their forum account is already linked to another Minecraft account,** they can still appeal. The page offers the Appeal button for that ban without linking.

Three faults found in the existing link flow are fixed with this:

- The link page doesn't work for visitors on a forum that guests can't view.
- If a code expires during sign-up, sending the form a second time creates an account that isn't linked, without saying so.
- An account that XenForo's spam check rejects is still linked, which ties the Minecraft account to an account nobody can use.

## Permissions

All four are new, in **CraftLink moderator permissions**, and **off for everyone** after the update, administrators included.

| Permission | Allows |
|---|---|
| Lift punishments | Lift, and accepting an appeal by lifting |
| Change punishment reasons | The reason in Change, and in accepting an appeal |
| Change when punishments end | The end in Change, and in accepting an appeal |
| Handle appeals | Reading, answering, voting on and denying appeals, and the staff count |

The first three also need **View punishments**, except on an appeal's own page.

## API (contract v1, additions only)

`GET handshake` lists `actions` and `appeals`. The second is listed even while appeals are off, so that turning them on needs no `/craftlink reload`.

| Call | Change |
|---|---|
| `POST jobs/claim` | New optional `types`, the job types this server can do now. Without it the forum hands out only `linked`, `unlinked` and `resync`, so older plugins never get an action. Actions are handed out before other jobs. |
| `POST servers/status` | New optional `actions`: `["punishment", "deportation"]`, or fewer. The forum uses it to say when no server can act. A report without it clears it. |
| `POST jobs/{id}/result` | New. The final answer to an action: `code` (`done`, `already_lifted` or `refused`), `reason` when refused, `warnings` (`mute_not_ended`, `mute_not_updated`, `group_not_removed` or none), and the punishment's `reason`, `ends_at` and `lifted` as they are now. |
| `POST appeal-codes` | New. `uuid` and `name`. Answers with `url`, and `code` and `expires_at`, both null when the player is already linked. 403 `craftlink_appeals_off` when appeals are off. |

Two job types are new, with one payload:

- **`punishment_action`** and **`deportation_action`**: `source`, `id`, `type`, `action` (`lift` or `change`), `expected` and `changes` (each with `reason`, `ends_at` or both; an `ends_at` of null means permanent), and `operator` (`name`, and `uuid` or null).

Reasons for a refusal: `expired`, `not_found`, `changed_since`, `is_deportation`, `not_deported`, `mute_not_active`, `mute_unknown`, `invalid` and `failed`. The forum has a phrase for each.

A result is accepted from the server that holds the job, even after its lease or the 15 minutes, and once. The plugin keeps the whole answer until the forum takes it.

### For the staff bot

Staff also see and vote on appeals in Discord, through the network's own bot (the private `Utilities` repo). `docs/bot-api.md` describes the calls: list appeals, read one, vote.

- **Its own scope,** `craftlink:appeals`. A game server's key can't read appeals, and the bot's can't do a game server's work.
- **Always as a member.** The bot knows each staff member's forum account from its `/link` command. It names that member now, and can send their own OAuth sign-in later, with the same calls. The forum checks the member each time, so a Discord role gives nobody a vote.
- **Asked, not told.** The bot already checks the forum each minute, so the forum sends no webhooks, and the bot needs no public address for this.
- **Voting only.** Accepting can mean choosing a shorter punishment, so decisions stay on the forum.

## Data

New tables, added to the install step and to `upgrade30070Step1`, and dropped on uninstall:

| Table | Holds |
|---|---|
| `xf_mcn_craftlink_action` | One row per action: the punishment's source and ID, a copy of it, what was asked, old and new values, who, when, state, answer, server, and the appeal if any |
| `xf_mcn_craftlink_appeal` | The punishment's source and ID, a copy of it, the forum account, state, whether it was lifted or changed, who decided and when, last message. A punishment can have several. |
| `xf_mcn_craftlink_appeal_message` | Appeal, author, whether staff, text or the form's questions and answers, number of files, date |
| `xf_mcn_craftlink_appeal_code` | Code, Minecraft account, server, expiry |
| `xf_mcn_craftlink_code_attempt` | Address and time of each wrong code, kept for a day |

Changed tables:

- **`xf_mcn_craftlink_punishment`:** the forum account that lifted it, `lifted_by_user_id` and `lifted_by_username`.
- **`xf_mcn_craftlink_server`:** `actions`.
- **`xf_mcn_craftlink_link_code`:** whether it came from a ban screen.

Rules:

- **The punishment changes only when the answer arrives,** never when staff press the button. A lift stores the time, so that a slightly older report can't open it again. Opening it again clears who lifted it, as today.
- **Actions and appeals point to the source and its ID,** not to the forum's row, because a full read can delete a row and store it again. While the row exists, pages show it. Otherwise they show the copy.
- **Merging members** moves their appeals, messages and actions. **Deleting** one keeps them under the old name. An appeal whose member is gone can be read only by staff.
- **Files** belong to the message they came with, through XenForo's attachment system.
- **Uninstalling** also removes alerts for appeals and actions, and appeals' files.

## Plugin

| Where | What |
|---|---|
| `core`, `punishment` | `PunishmentActor`, which the LibertyBans module implements, and `DeportationActor`, which the Deportation module implements. Modules add them to `PunishmentRegistry`. |
| `core`, `job` | One handler for both action types, and a fourth `JobOutcome` that carries a final answer. The types sent with a claim are read from the registry each time. |
| `core`, `ForumApi` | The two new calls and the new fields |
| `core`, `appeal` | Asking for codes, with the time limit, the short memory and the limit of four |
| `modules/libertybans` | Lifting, changing, and the login listener |
| `modules/deportation` | Calls `DeportationActions` from a class of its own, so that 2.2.2 loses only actions, not the deportation labels |
| `platform/paper-plugin` | `refuse-forum-actions`, the ban screen lines in `messages.yml`, and what this server can do in `/craftlink status` |

Actions run on the CraftLink thread, after link jobs. When LibertyBans doesn't answer, only that action waits: link jobs carry on.

## Failures

| Situation | What happens |
|---|---|
| The server stops after lifting but before answering | Another try finds it lifted and answers `already_lifted`. The log shows the action, but nobody is credited. |
| LibertyBans is down | The action comes back until 15 minutes are over, then shows **Not confirmed**. |
| The forum is updated, the servers aren't | No server offers actions, so the buttons say that no game server can do it. Appeals work from the forum. There are no ban screen codes, and appeals can be denied but not accepted. |
| The servers are updated, the forum isn't | Nothing changes from today. After updating the forum, run `/craftlink reload` on each server, because a server learns what the forum offers only when it connects. |
| Two staff act at once | The second is told that an action is already pending. |
| The lift works, but the player still can't join | The page says only that this punishment is lifted. Another ban, perhaps on their address, may still apply. |

## Security and privacy

- **The forum can now change punishments in game.** Someone who takes over a staff account could lift bans. The separate permissions, the log and the server setting limit this. The README recommends two-step verification for staff who hold them.
- **Codes appear in the server log,** because Paper logs the ban screen. Anyone who reads the log, or sees a screenshot, could use a live code to link that Minecraft account to their own forum account. A code works once and lasts 30 minutes, the page names the account, and an administrator can unlink a wrong one.
- **The bot's key can act as any forum member,** as it already could before this. Once staff vote with their own sign-in, voting no longer needs that power.
- **IP addresses still never leave the game server.** The forum stores the addresses of people who enter wrong codes, for a day.
- **Text from players and staff** is shown as plain text, never as BB code or HTML. Links in it can be clicked.

## Conventions

The playbook skills `design`, `threading`, `configuration`, `localisation`, `modules`, `testing` and `release` apply.

## Testing

Each item is written test-first.

- **`core` and module unit tests:** each answer and refusal; a repeat after a lost answer; LibertyBans slow, failing or refusing; a change that is already made; a mute that is a deportation; Deportation 2.2.2; the setting turned on mid-way; the code's time limit, memory and limit of four; a ban on an address, on a shared address, and two bans at once.
- **Deportation:** its own tests for lift and change, including an offline player, a wrong mute ID, a long reason, a failed mute edit, the same change twice and a release on another server. In CraftLink: every outcome, and the mute left alone after `FAILED` or no answer.
- **Contract:** samples for the new calls and fields, tested by both halves, and a claim without `types`.
- **PHPUnit, the form:** each question type; required and follow-up answers, also when one that wasn't due is sent; a form that is off, empty, deleted or edited later; Advanced Forms off; nothing posted anywhere else; files opened by the player, staff, another member and a guest.
- **PHPUnit:** permissions, and nobody acting on their own punishment; one pending action; answers late, twice and from the wrong server; what the regular sync does before and after an answer; the 15 minutes; appeals by an unconfirmed member; a deleted member's appeal hidden from guests; the cooldown, at 0 days, after a reopened appeal and from another forum account; accepting without each permission; merging; code limits; short codes refused by the link page.
- **Playwright:** lift and change with an answer sent as a game server would; the log; an appeal from the code through sign-up, message, reply, deny, accept by lifting and accept by changing; the same for a member who logs in, and for one linked to another account; staff names hidden; the staff count.
- **Layout:** 390, 1280, 1600, 1920 and 2560 wide, at full width and dark. The player page and profile tab need their own phone layout for the buttons.
- **Upgrade** from 0.2.0, clean install and uninstall, as in CLAUDE.md.
- **By hand on two live servers,** with LibertyBans 1.2.0-M1 and Deportation 2.3.0: every action on every type; a lifted mute on the other server; two servers at once; a server stopped mid-action; the ban screen on Java, on Bedrock and at a large text size; the forum stopped while a banned player joins.

## Documentation and release

- **Order:** Deportation 2.3.0, then the forum, then the game servers.
- **README, for owners:**
  - turn on **Punishment appeals** and give the permissions
  - set LibertyBans' `synchronization.mode` to `ANSI_SQL`
  - replace the "Appeal Your Punishment" lines in LibertyBans' ban layout, for example with "Banned by name? Join again for an appeal code."
  - add `/link` to Deportation's `allowed-commands`, so that deported players can link
- The contract README and CLAUDE.md are updated with the code.

## Known limitations

- **Some players can't use this:** anyone banned from the forum itself, anyone whose sign-up the forum refuses, and anyone banned only by address. They need another way to reach staff.
- **A player who lost the forum account they are linked to** can't appeal from a new one until an administrator unlinks the old one. If the old account has an open appeal, staff must decide it first, and the cooldown then applies.
- **No code at the moment of the ban.** The player has to join once more.
- **A changed mute shows its old text** for about 20 seconds when the player tries to chat.
- **A changed reason or end can briefly show the old value** on the forum, for up to about a minute, if the regular sync had read it just before.
- **Nobody is told in game** about an action from the forum, apart from what LibertyBans and Deportation tell the player.
- **Changing a punishment can reach others.** With LibertyBans' stricter address settings, it is enforced again on every account that matches.
- **A deported player whose mute was lifted with `/unmute`** shows as lifted on the forum, so the deportation can't be lifted or appealed there. Use `/undeport`.
- **An ordinary mute given to a deported player** whose deportation mute was ended with `/unmute` can't be lifted or changed from the forum while they are deported.
- **Files only with the form's answers.** In a reply, players can paste a link to a screenshot.
- **One form for all punishment types.** Follow-up questions can tell them apart.
- **Servers in offline mode** never show codes.
