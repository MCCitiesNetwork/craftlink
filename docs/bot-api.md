# API for a staff bot

A bot can show appeals to staff and pass on their votes. With a second scope, it can also pass on their replies and decisions.

This is separate from the game servers' API in `contract/v1`, and needs CraftLink 0.3.0 on the forum.

## Access

Every call needs the scope **Read CraftLink appeals and vote on them** (`craftlink:appeals`), and is made as a forum member. The calls that reply or decide also need the scope **Reply to and decide CraftLink appeals** (`craftlink:appeals_decide`). Leave it off if the bot should only show appeals. Whoever gets hold of a key that has both can lift punishments.

There are two ways to call:

| | Headers | Notes |
|---|---|---|
| The bot's own key | `XF-Api-Key`, and `XF-Api-User` with the member's user ID | Needs a super user key. Whoever holds it can act as any member, so keep it secret and give it only the scopes it needs. |
| The member's own sign-in | `Authorization: Bearer <access token>` | From an OAuth client that is allowed the scope. The bot can then act only for members who signed in. |

The member needs the permission **Handle appeals**. These calls never show anyone an appeal of their own, or one about their own Minecraft account, and nobody can vote on one.

With `api_bypass_permissions=1`, a super user key reads every appeal, whichever member it names. It doesn't help with a vote, a reply or a decision: those always need a member who may do it on the forum too.

## Calls

All are under `/api/craftlink/`. Times are Unix seconds. Send bodies as a form, or as JSON with the header `Content-Type: application/json` and nothing after it: XenForo ignores a JSON body when a character set is added.

### `GET appeals`

The appeals that are still undecided, oldest first, 50 to a page (`page`). Answers with `appeals` and `pagination`.

```json
{
  "id": 12,
  "url": "https://forum.example.com/appeals/12/",
  "state": "open",
  "outcome": null,
  "player": {"uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch", "forum_name": "notch_forum"},
  "punishment": {"type": "ban", "reason": "Griefing", "started_at": 1798761600, "ends_at": null},
  "opened_at": 1798762000,
  "decided_at": null,
  "waiting_for": "staff",
  "message_count": 1,
  "votes": {"for": 2, "against": 1},
  "your_vote": "for",
  "can_vote": true,
  "actions": {"reply": true, "deny": true, "lift": true, "change_reason": false, "change_end": true},
  "pending_action": null
}
```

| Field | Values |
|---|---|
| `state` | `open`, `accepted`, `denied`, or `ended` when the punishment was lifted or ran out before a decision. A denied appeal can be reopened. |
| `outcome` | `lifted` or `changed` when accepted, else null |
| `punishment` | As it is now. `type` is `ban`, `mute`, `warn` or `deportation`. A null `ends_at` means permanent. |
| `waiting_for` | `staff` or `player`, null when the appeal isn't open |
| `your_vote` | `for`, `against` or null, for the member the call is made as |
| `actions` | What the member the call is made as may do now, or null when the key lacks `craftlink:appeals_decide`. All are false once the appeal isn't open. Missing before CraftLink 0.5.0. |
| `pending_action` | `lift` or `change` while a game server is being asked, else null. Nobody can accept or deny until it has answered. `actions` doesn't take this into account. Missing before CraftLink 0.5.0. |

### `GET appeals/{id}`

Answers with `appeal`: the fields above, and `messages`, oldest first:

```json
{"author": "notch_forum", "is_staff": false, "sent_at": 1798762000, "text": "",
 "answers": [{"question": "What happened?", "answer": "It wasn't me"}], "files": ["proof.png"],
 "attachments": [{"id": 5, "name": "proof.png", "size": 48213}]}
```

- `text` and `answers` are plain text that the player typed. Escape them before showing them.
- `author` is "Staff" for staff messages, unless the member has **View punishment staff**.
- `files` has names only. `attachments` has the same files, with their size in bytes. It needs CraftLink 0.4.1.

### `GET appeals/{id}/file`

`file_id` is the `id` of one of the appeal's `attachments`. Answers with the file itself, not JSON. Whoever may read the appeal may read its files. A file of anything else answers 404. Needs CraftLink 0.4.1.

### `POST appeals/{id}/vote`

`vote` is `for`, `against` or `none`, which takes the vote back. A new vote replaces the member's last one. Answers with `appeal`, without messages. Votes decide nothing, and the player never learns of them, so show them only to staff.

### Replying and deciding

These need CraftLink 0.5.0, the scope `craftlink:appeals_decide`, and a member who may do the same on the forum. They answer with `appeal`, without messages. After any 4xx, nothing was stored.

Every call needs `message`: text of at most 2,000 characters, which the player can read. Send an empty string to deny or accept without one. A reply can't be empty.

| Call | Body | What it does |
|---|---|---|
| `POST appeals/{id}/reply` | `message` | Adds a staff reply. A member can send one every 30 seconds. |
| `POST appeals/{id}/deny` | `message` | Denies the appeal |
| `POST appeals/{id}/accept` | `action`, `message`, and for a change the fields below | Asks a game server to lift or change the punishment |

`action` is `lift` or `change`. The appeal stays open, with `pending_action` set, until a game server has done it. That usually takes less than a minute. After 15 minutes without an answer, or when the server refuses, `pending_action` is null again and staff can try again.

A change takes a new `reason`, a new `ends_at`, or both. Leave out what should stay as it is.

- With `reason`, send `expected_reason`: the reason the member saw, exactly as `punishment` gave it.
- With `ends_at`, send `expected_ends_at`. Both are Unix seconds, and 0 means permanent. Null is refused. An end in the same minute as the old one counts as no change.

If the punishment no longer has the expected values, the answer is `craftlink_changed_since`. Show the member the new ones before they try again.

## Errors

| Status | Code | Meaning |
|---|---|---|
| 400 | `craftlink_invalid_vote` | The vote isn't `for`, `against` or `none` |
| 400 | `attachment_cannot_be_shown_at_this_time` | The file is missing from the forum's disk |
| 400 | `craftlink_invalid_message` | The message is missing, too long or not text, or a reply is empty |
| 400 | `craftlink_invalid_action` | The action isn't `lift` or `change` |
| 400 | `craftlink_invalid_change` | An expected value is missing, or a value has the wrong type |
| 400 | `craftlink_action_nothing` | The change changes nothing |
| 400 | `craftlink_action_end_past` | The new end isn't in the future, or is after the year 9999 |
| 400 | `craftlink_action_reason_empty`, `craftlink_action_reason_long`, `craftlink_action_reason_text` | The new reason is empty, too long, or has text that isn't allowed. The error's message says which. |
| 403 | `craftlink_no_permission` | The member may not handle this appeal, or any, or may not lift or change punishments that way |
| 403 | `craftlink_two_step_needed` | The forum requires the member to turn on two-step verification first |
| 403 | Others | XenForo's own refusals, for example for a banned or locked account. Show the error's message. |
| 403 | `missing_scope` | The key or token lacks the scope |
| 404 | `craftlink_appeal_not_found` | There is no such appeal |
| 404 | `requested_page_not_found` | The appeal has no file with this `file_id` |
| 404 | `endpoint_not_found` | CraftLink on the forum is older than the call needs |
| 409 | `craftlink_appeal_closed` | It was decided, or the punishment is over |
| 409 | `craftlink_action_pending` | A game server is still being asked |
| 409 | `craftlink_action_not_active` | The punishment is over |
| 409 | `craftlink_action_no_server` | No game server can do this right now |
| 409 | `craftlink_changed_since` | The punishment no longer has the expected reason or end |
| 429 | `craftlink_too_soon` | The member replied less than 30 seconds ago. `params.seconds` says how long to wait. |

## Keeping up to date

The forum sends nothing by itself. Ask for `GET appeals` about once a minute. When an appeal is missing from the list, `GET appeals/{id}` tells how it ended.
