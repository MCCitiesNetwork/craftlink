// Checks the handshake and link-code endpoints against the real XenForo API.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, apiCall: call, keyOf, idOf } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const setOption = (name, value) => php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', name, value);
const setGuestView = value => {
  sql(`UPDATE xf_permission_entry SET permission_value='${value}' WHERE user_group_id=1 AND user_id=0 AND permission_group_id='general' AND permission_id='view'`);
  php('rebuild.php');
};

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A');
  let r;

  r = await call('GET', 'handshake', null);
  check('no key is refused', r.code, 'no_api_key_in_request');
  r = await call('GET', 'handshake', keyOf('CraftLink test no scope'));
  check('a key without the scope is refused', [r.status, r.code], [403, 'missing_scope']);
  r = await call('GET', 'handshake', A);
  check('the handshake names the API version, add-on version and key', [r.status, r.json],
    [200, { api_version: 1, addon_version: '0.1.0', server_name: 'CraftLink test A' }]);

  // A private forum: guests may not view. The game server must still get through.
  setGuestView('unset');
  try {
    r = await call('GET', 'handshake', A);
    check('a private forum still answers the game server', r.status, 200);
  } finally {
    setGuestView('allow');
  }
  setOption('boardActive', '0');
  try {
    r = await call('GET', 'handshake', A);
    check('a closed board still answers the game server', r.status, 200);
  } finally {
    setOption('boardActive', '1');
  }

  const before = Math.floor(Date.now() / 1000);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: 'Notch' });
  check('a link code is issued', r.status, 200);
  check('the url points at the link page', /craftlink\/link\/[0-9a-f]{32}\/$/.test(r.json && r.json.url), true);
  check('the code lasts 10 minutes', Math.abs((r.json && r.json.expires_at) - (before + 600)) <= 5, true);
  check('the code remembers the key that asked', sql(`SELECT api_key_id FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`), idOf('CraftLink test A'));
  const firstCode = sql(`SELECT code FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`);

  r = await call('POST', 'link-codes', A, { uuid: NOTCH.replace(/-/g, '').toUpperCase(), name: 'Notch' });
  check('an unhyphenated upper-case uuid is accepted', r.status, 200);
  check('a new code replaces the old one', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`), '1');
  check('the code changed', sql(`SELECT code FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${NOTCH}'`) !== firstCode, true);

  r = await call('POST', 'link-codes', A, { uuid: 'nope', name: 'Notch' });
  check('an invalid uuid is refused', [r.status, r.code], [400, 'craftlink_invalid_uuid']);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: 'a name with spaces' });
  check('an invalid name is refused', [r.status, r.code], [400, 'craftlink_invalid_name']);
  r = await call('POST', 'link-codes', A, { uuid: '00000000-0000-0000-0009-01f64f2a1b3c', name: '.Steve' });
  check('a Floodgate name with its prefix is accepted', r.status, 200);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: '..Steve' });
  check('only one prefix character is allowed', [r.status, r.code], [400, 'craftlink_invalid_name']);

  sql(`INSERT INTO xf_mcn_craftlink_link (user_id, minecraft_uuid, minecraft_name, link_date) SELECT user_id, '${NOTCH}', 'Notch', UNIX_TIMESTAMP() FROM xf_user WHERE username='cl_player'`);
  r = await call('POST', 'link-codes', A, { uuid: NOTCH, name: 'Notch' });
  check('an already linked account is a conflict naming the forum user', [r.status, r.code, r.json && r.json.errors[0].params],
    [409, 'craftlink_already_linked', { forum_username: 'cl_player' }]);
  done();
})().catch(e => { console.error(e); process.exit(2); });
