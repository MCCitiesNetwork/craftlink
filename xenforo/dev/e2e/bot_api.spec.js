// A staff bot reading appeals and passing on votes over real HTTP. The rules are PHPUnit tests; this covers
// what only a real request shows: a key that acts for a member, and a member's own OAuth token.
const { sql, check, apiCall, keyOf, userId, pub, NOTCH, reset, dev, withOptions, linkPlayer, addPunishment } = require('./lib');
const { test } = require('@playwright/test');

test('A staff bot reads appeals and passes on votes', async () => {
  reset();
  dev('makeModerator', 'cl_mod', 'handleAppeals');
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  addPunishment(1);
  sql(`INSERT INTO xf_mcn_craftlink_appeal (source, source_id, punishment_type, minecraft_uuid, minecraft_name, reason, start_date, end_date, user_id, username, state, outcome, create_date, last_message_date, awaiting_staff)
    VALUES ('libertybans', 1, 'ban', '${NOTCH}', 'Notch', 'Griefing', 1, 0, ${userId('cl_player')}, 'cl_player', 'open', '', 1, 1, 1)`);
  const id = Number(sql('SELECT MAX(appeal_id) FROM xf_mcn_craftlink_appeal'));
  sql(`INSERT INTO xf_mcn_craftlink_appeal_message (appeal_id, user_id, username, is_staff, message, answers, message_date) VALUES (${id}, ${userId('cl_player')}, 'cl_player', 0, 'Sorry <b>&amp; "hi"</b> 🙂', '[]', 1)`);
  const key = keyOf('CraftLink test bot');
  const as = (user, extra = {}) => ({ 'XF-Api-User': String(userId(user)), ...extra });
  const ask = (method, route, headers, body) => apiCall(method, route, key, body, headers);

  await withOptions({ mcnCraftlinkAppeals: 1 }, async () => {
    const list = (await ask('GET', 'appeals', as('cl_mod'))).json;
    check('staff see the open appeal', list.appeals.map(a => a.id), [id]);
    check('its address opens it on the forum', (await fetch(list.appeals[0].url)).status < 500 && list.appeals[0].url.includes(`appeals/${id}/`), true);
    const one = (await ask('GET', `appeals/${id}`, as('cl_mod'))).json.appeal;
    check('the text arrives as it was typed', one.messages[0].text, 'Sorry <b>&amp; "hi"</b> 🙂');

    const vote = (headers, value) => ask('POST', `appeals/${id}/vote`, headers, { vote: value });
    const voted = await vote(as('cl_mod'), 'for');
    check('a vote counts for the member the bot names', [voted.status, voted.json.appeal.votes, voted.json.appeal.your_vote], [200, { for: 1, against: 0 }, 'for']);
    check('it is that member\'s vote on the forum', sql('SELECT CONCAT(user_id, "/", is_for) FROM xf_mcn_craftlink_appeal_vote'), `${userId('cl_mod')}/1`);
    check('a member who is not staff is refused', (await vote(as('cl_other'), 'for')).code, 'craftlink_no_permission');
    check('so is the player', (await vote(as('cl_player'), 'for')).code, 'craftlink_no_permission');
    const bypass = await ask('POST', `appeals/${id}/vote&api_bypass_permissions=1`, as('cl_other'), { vote: 'for' });
    check('bypassing permissions gives nobody a vote', bypass.code, 'craftlink_no_permission');
    check('but it reads', (await ask('GET', 'appeals&api_bypass_permissions=1', as('cl_other'))).json.appeals.length, 1);
    check('a game server\'s key reads no appeals', (await apiCall('GET', 'appeals', keyOf('CraftLink test A'))).status, 403);

    try {
      const token = { Authorization: `Bearer ${dev('accessToken', 'cl_mod', 'craftlink:appeals')}` };
      const own = await apiCall('POST', `appeals/${id}/vote`, null, { vote: 'against' }, token);
      check('a member\'s own sign-in votes as them', [own.status, own.json && own.json.appeal && own.json.appeal.votes], [200, { for: 0, against: 1 }]);
      check('it reaches nothing else', (await apiCall('GET', 'handshake', null, undefined, token)).status, 403);
    } finally {
      dev('removeAccessTokens');
    }
  });
});

test('A staff bot replies to appeals and decides them', async () => {
  reset();
  dev('makeModerator', 'cl_mod', 'handleAppeals,liftPunishments,changePunishmentReason,changePunishmentEnd');
  dev('makeModerator', 'cl_mod2', 'handleAppeals');
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  const reason = 'Griefing "spawn" & más 🙂';
  const opened = [1, 2].map(sourceId => {
    addPunishment(sourceId, { reason });
    sql(`INSERT INTO xf_mcn_craftlink_appeal (source, source_id, punishment_type, minecraft_uuid, minecraft_name, reason, start_date, end_date, user_id, username, state, outcome, create_date, last_message_date, awaiting_staff)
      VALUES ('libertybans', ${sourceId}, 'ban', '${NOTCH}', 'Notch', 'Griefing', 1, 0, ${userId('cl_player')}, 'cl_player', 'open', '', 1, 1, 1)`);
    return Number(sql('SELECT MAX(appeal_id) FROM xf_mcn_craftlink_appeal'));
  });
  const [first, second] = opened;
  const bot = keyOf('CraftLink test deciding bot'), server = keyOf('CraftLink test A');
  const as = user => ({ 'XF-Api-User': String(userId(user)) });
  const ask = (user, what, body, key = bot) => apiCall('POST', what, key, body, as(user));
  const stored = () => sql('SELECT (SELECT COUNT(*) FROM xf_mcn_craftlink_appeal_message), (SELECT COUNT(*) FROM xf_mcn_craftlink_action), (SELECT GROUP_CONCAT(state) FROM xf_mcn_craftlink_appeal)');

  await withOptions({ mcnCraftlinkAppeals: 1 }, async () => {
    sql("DELETE FROM xf_flood_check WHERE flood_action='mcn_craftlink_appeal'");
    const before = stored();
    check('the reading key can not reply', (await ask('cl_mod', `appeals/${first}/reply`, { message: 'Hi' }, keyOf('CraftLink test bot'))).code, 'missing_scope');
    check('bypassing permissions decides nothing', (await ask('cl_other', `appeals/${first}/deny&api_bypass_permissions=1`, { message: '' })).code, 'craftlink_no_permission');
    check('staff who may not lift can not accept', (await ask('cl_mod2', `appeals/${first}/accept&api_bypass_permissions=1`, { action: 'lift', message: '' })).code, 'craftlink_no_permission');
    check('nothing was stored', stored(), before);

    const reply = await ask('cl_mod', `appeals/${first}/reply`, { message: 'What <b>happened</b>? 🙂' });
    check('a reply is stored', [reply.status, reply.json.appeal.waiting_for, reply.json.appeal.message_count], [200, 'player', 1]);
    check('as that member, as typed', sql('SELECT CONCAT(user_id, "/", is_staff, "/", message) FROM xf_mcn_craftlink_appeal_message'), `${userId('cl_mod')}/1/What <b>happened</b>? 🙂`);
    const soon = await ask('cl_mod', `appeals/${first}/reply`, { message: 'And?' });
    check('a second one right after has to wait', [soon.status, soon.code, soon.json.errors[0].params.seconds > 0], [429, 'craftlink_too_soon', true]);

    await apiCall('POST', 'servers/status', server, { players_online: 1, players_max: 10, actions: ['punishment'] });
    const seen = (await apiCall('GET', `appeals/${first}`, bot, undefined, as('cl_mod'))).json.appeal;
    check('the bot is told what the member may do', seen.actions, { reply: true, deny: true, lift: true, change_reason: true, change_end: true });
    const ends = Math.floor(Date.now() / 1000) + 86400;
    const change = { action: 'change', message: 'Shortened', reason: 'Griefing', expected_reason: seen.punishment.reason, ends_at: ends, expected_ends_at: seen.punishment.ends_at ?? 0 };
    check('a change based on an old reason is refused', (await ask('cl_mod', `appeals/${first}/accept`, { ...change, expected_reason: 'Old' })).code, 'craftlink_changed_since');
    const accepted = await ask('cl_mod', `appeals/${first}/accept`, change);
    check('accepting waits for a game server', [accepted.status, accepted.json.appeal.state, accepted.json.appeal.pending_action], [200, 'open', 'change']);
    check('nobody else can decide meanwhile', (await ask('cl_mod2', `appeals/${first}/deny`, { message: '' })).code, 'craftlink_action_pending');

    const { json } = await apiCall('POST', 'jobs/claim', server, { types: ['punishment_action'] });
    check('the server is asked for that change', json.jobs.map(j => [j.payload.action, j.payload.expected, j.payload.changes]), [['change', { reason, ends_at: null }, { reason: 'Griefing', ends_at: ends }]]);
    check('its answer is taken', (await apiCall('POST', `jobs/${json.jobs[0].id}/result`, server, { code: 'done', reason: null, warnings: [], punishment: null })).status, 200);
    const after = (await apiCall('GET', `appeals/${first}`, bot, undefined, as('cl_mod'))).json.appeal;
    check('then the appeal is accepted', [after.state, after.outcome, after.pending_action, after.punishment.reason, after.punishment.ends_at], ['accepted', 'changed', null, 'Griefing', ends]);

    // XenForo reads no JSON body with a character set in its header, which must not deny without the message.
    const headers = { 'XF-Api-Key': bot, ...as('cl_mod2') };
    const unread = await fetch(`${pub}api/craftlink/appeals/${second}/deny`, { method: 'POST',
      headers: { ...headers, 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify({ message: 'Because' }) });
    check('a deny whose message did not arrive is refused', (await unread.json()).errors?.[0].code, 'craftlink_invalid_message');
    const form = await fetch(`${pub}api/craftlink/appeals/${second}/deny`, { method: 'POST', headers, body: new URLSearchParams({ message: 'Größe & 🙂' }) });
    const denied = { status: form.status, json: await form.json() };
    check('a form body works too', sql('SELECT message FROM xf_mcn_craftlink_appeal_message ORDER BY message_id DESC LIMIT 1'), 'Größe & 🙂');
    check('denying is immediate', [denied.status, denied.json.appeal.state, denied.json.appeal.actions.deny], [200, 'denied', false]);
    check('and only once', (await ask('cl_mod2', `appeals/${second}/deny`, { message: '' })).code, 'craftlink_appeal_closed');
  });
  sql("DELETE FROM xf_user_alert WHERE content_type='mcn_craftlink_appeal'; DELETE FROM xf_flood_check WHERE flood_action='mcn_craftlink_appeal'");
});
