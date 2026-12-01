// Fails when a real API response drifts from contract/v1. Compares key sets and JSON types, not values.
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');
const { sql, check, done, D, E, apiCall: call, keyOf } = require('./lib');
const sample = n => JSON.parse(fs.readFileSync(path.resolve(E, '../../../contract/v1', n), 'utf8'));
const shape = v => Array.isArray(v) ? (v.length ? [shape(v[0])] : []) : v && typeof v === 'object'
  ? Object.fromEntries(Object.keys(v).sort().map(k => [k, shape(v[k])])) : typeof v;
const same = (n, real, file) => check(n, shape(real), shape(sample(file)));

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A');
  const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
  same('handshake', (await call('GET', 'handshake', A)).json, 'handshake.response.json');
  same('link code', (await call('POST', 'link-codes', A, sample('link-codes.request.json'))).json, 'link-codes.response.json');
  sql(`INSERT INTO xf_mcn_craftlink_link (user_id, minecraft_uuid, minecraft_name, link_date) SELECT user_id, '${NOTCH}', 'Notch', 0 FROM xf_user WHERE username='cl_player'`);
  same('already linked', (await call('POST', 'link-codes', A, sample('link-codes.request.json'))).json, 'link-codes.already-linked.response.json');
  same('group report', (await call('POST', 'players/groups', A, sample('players-groups.request.json'))).json, 'players-groups.response.json');
  same('group report, not linked', (await call('POST', 'players/groups', A, { ...sample('players-groups.request.json'), uuid: '00000000-0000-4000-8000-0000000000ff' })).json, 'players-groups.not-linked.response.json');
  same('empty claim', (await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))).json, 'jobs-claim.empty.response.json');
  sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, create_date) VALUES ('linked', '${NOTCH}', 'Notch', '{"forum_user_id":3,"forum_username":"Steve"}', 0)`);
  const claimed = (await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))).json;
  same('claim', claimed, 'jobs-claim.response.json');
  const id = claimed.jobs[0].id;
  same('fail', (await call('POST', `jobs/${id}/fail`, A, sample('job-fail.request.json'))).json, 'job-fail.response.json');
  await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'));
  same('complete', (await call('POST', `jobs/${id}/complete`, A)).json, 'job-complete.response.json');
  same('missing scope', (await call('GET', 'handshake', keyOf('CraftLink test no scope'))).json, 'error.missing-scope.response.json');
  done();
})().catch(e => { console.error(e); process.exit(2); });
