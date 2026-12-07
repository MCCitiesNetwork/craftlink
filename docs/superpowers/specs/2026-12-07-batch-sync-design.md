# Batch sync

## Problem

"Resync all linked players" queued one job per linked player. A game server then sent two requests
per job (the player's groups, then "done") and started the next batch at once, so 10,532 jobs came
to about 21,000 requests at 275 a minute. A rate limit in front of the forum (300 a minute per IP)
turned the server away with 429s.

## Goal

The same work in far fewer requests, at a pace that stays under ordinary rate limits, with the same
guarantees as before:

- a job is reported done only after its work is done, and for a resync, only after the forum has
  taken that player's groups (or said they aren't linked);
- one bad player never holds up the others;
- a forum or plugin that doesn't know the new calls keeps working.

## API (contract v1, additions only)

- **`GET handshake`** gains `features`, a list. A forum with the new calls lists `"batch"`. A missing
  list means no features.
- **`POST players/groups-batch`** takes `players`, a list of 1–50 items, each shaped like the body of
  `POST players/groups`. Each item is checked and applied on its own. The reply is `results`: one
  item per player, in order, with `uuid` and `code`. `code` is null when the groups were taken, or
  the error code the single call would have given (`craftlink_not_linked`,
  `craftlink_invalid_uuid`, `craftlink_invalid_name`, `craftlink_invalid_groups`), or
  `craftlink_report_failed` when storing failed on the forum. Only a malformed envelope gets a 400
  (`craftlink_invalid_batch`).
- **`POST jobs/complete-batch`** takes `ids`, a list of 1–50 job ids. It completes those this key
  holds, the same rule as `jobs/{id}/complete`, and ignores the rest, which another server now holds.
  `jobs/complete` can't be used: the job route reads it as `jobs/{id}/complete` with no id.

## Plugin

- **Handshake.** The plugin remembers whether the forum lists `batch`. Without it, the batch calls
  fall back to the single calls, one per player or job, so the update order doesn't matter. A server
  learns about a forum upgrade at its next start or `/craftlink reload`.
- **Resync jobs as a group.** The dispatcher runs a batch's resync jobs together: it loads each
  player's groups, sends one groups-batch, and then each job is done (taken or not linked), failed
  (rejected, or the permission plugin couldn't load that player), or left for its lease to run out
  (an outage, or the lease running out before that player was loaded). Other job types run one at a
  time as before.
- **One "done" report per batch.** Jobs whose work ran are reported with one complete-batch at the
  end of the batch, and owed reports (that didn't land earlier) are resent the same way.
- **Group reports from joins and LuckPerms changes** are flushed with one groups-batch instead of one
  request per player. A player whose item comes back `craftlink_report_failed` counts a server error
  towards the existing three tries. A whole-batch server error ends the flush and puts everyone back
  without counting a try, since the forum is failing as a whole.
- **Pace.** A batch claims up to 50 jobs, the forum's limit, or 20, as before, from a forum without
  `batch`, since there each job costs its own requests. When more jobs wait, the next cycle starts
  after 2 seconds, not at once. A 429 or 503 with `Retry-After` in seconds waits that long, if longer
  than the backoff, up to the backoff's 300-second cap.

## Expected load

A full batch of 50 resync jobs costs about three requests: claim, groups-batch, complete-batch. A
cycle takes about 2.5 seconds, so a resync of 10,500 players takes about 210 cycles, about 9 minutes,
at roughly 70 requests a minute.
