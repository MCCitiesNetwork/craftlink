// A staff bot reading appeals and passing on votes over real HTTP. The rules are PHPUnit tests; this covers
// what only a real request shows: a key that acts for a member, and a member's own OAuth token.
const { sql, check, apiCall, keyOf, userId, NOTCH, reset, dev, withOptions, linkPlayer, addPunishment } = require('./lib');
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
