# API for a staff bot

A bot can show appeals to staff and pass on their votes. It can't accept, deny, reply or lift anything: staff do that on the forum.

This is separate from the game servers' API in `contract/v1`, and needs CraftLink 0.3.0 on the forum.

## Access

Every call needs the scope **Read CraftLink appeals and vote on them** (`craftlink:appeals`), and is made as a forum member. There are two ways:

| | Headers | Notes |
|---|---|---|
| The bot's own key | `XF-Api-Key`, and `XF-Api-User` with the member's user ID | Needs a super user key. Whoever holds it can act as any member, so keep it secret and give it only the scopes it needs. |
| The member's own sign-in | `Authorization: Bearer <access token>` | From an OAuth client that is allowed the scope. The bot can then act only for members who signed in. |

The member needs the permission **Handle appeals**. These calls never show anyone an appeal of their own, or one about their own Minecraft account, and nobody can vote on one.

With `api_bypass_permissions=1`, a super user key reads every appeal, whichever member it names. It doesn't help with a vote: that always needs a member who may handle the appeal.

## Calls

All are under `/api/craftlink/`. Times are Unix seconds. Send bodies as JSON or as a form.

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
  "can_vote": true
}
```

| Field | Values |
|---|---|
| `state` | `open`, `accepted`, `denied`, or `ended` when the punishment was lifted or ran out before a decision. A denied appeal can be reopened. |
| `outcome` | `lifted` or `changed` when accepted, else null |
| `punishment` | As it is now. `type` is `ban`, `mute`, `warn` or `deportation`. A null `ends_at` means permanent. |
| `waiting_for` | `staff` or `player`, null when the appeal isn't open |
| `your_vote` | `for`, `against` or null, for the member the call is made as |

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

## Errors

| Status | Code | Meaning |
|---|---|---|
| 400 | `craftlink_invalid_vote` | The vote isn't `for`, `against` or `none` |
| 400 | `attachment_cannot_be_shown_at_this_time` | The file is missing from the forum's disk |
| 403 | `craftlink_no_permission` | The member may not handle this appeal, or any |
| 403 | `missing_scope` | The key or token lacks the scope |
| 404 | `craftlink_appeal_not_found` | There is no such appeal |
| 404 | `requested_page_not_found` | The appeal has no file with this `file_id` |
| 404 | `endpoint_not_found` | CraftLink on the forum is older than 0.3.0 |
| 409 | `craftlink_appeal_closed` | It was decided, or the punishment is over |

## Keeping up to date

The forum sends nothing by itself. Ask for `GET appeals` about once a minute. When an appeal is missing from the list, `GET appeals/{id}` tells how it ended.
