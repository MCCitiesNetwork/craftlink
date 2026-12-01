// The server status endpoint: stores the latest report per API key.
const { execFileSync } = require('child_process');
const { sql, check, done, D, E, apiCall: call, keyOf, idOf } = require('./lib');

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A'), aId = idOf('CraftLink test A');
  const row = () => sql(`SELECT CONCAT(players_online, '/', players_max, ' ', version, ' ', report_date >= UNIX_TIMESTAMP() - 5) FROM xf_mcn_craftlink_server WHERE api_key_id=${aId}`);
  let r;

  r = await call('POST', 'servers/status', A, { players_online: 12, players_max: 100, version: '26.3' });
  check('a status report is stored', [r.status, r.json, row()], [200, { success: true }, '12/100 26.3 1']);
  r = await call('POST', 'servers/status', A, { players_online: 3, players_max: 100, version: '26.3' });
  check('a later report replaces it', row(), '3/100 26.3 1');
  r = await call('POST', 'servers/status', A, { players_online: -1, players_max: 100, version: '26.3' });
  check('a negative count is refused', [r.status, r.code], [400, 'craftlink_invalid_status']);
  r = await call('POST', 'servers/status', A, { players_online: 'lots', players_max: 100, version: '26.3' });
  check('a count that is not a number is refused', [r.status, r.code], [400, 'craftlink_invalid_status']);
  r = await call('POST', 'servers/status', keyOf('CraftLink test no scope'), { players_online: 1, players_max: 1, version: 'x' });
  check('a key without the scope is refused', [r.status, r.code], [403, 'missing_scope']);
  sql('DELETE FROM xf_mcn_craftlink_server');
  done();
})().catch(e => { console.error(e); process.exit(2); });
