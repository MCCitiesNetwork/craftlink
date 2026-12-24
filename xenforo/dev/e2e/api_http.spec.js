// The API over real HTTP, as the plugin calls it. The endpoints' rules are PHPUnit tests in
// xenforo/php-tests; this covers what only a real request shows: the JSON wire format against
// contract/v1, API key handling on a private or closed forum, and two servers claiming at once.
const fs = require('fs');
const path = require('path');
const { E, sql, check, setGuestView, keyOf, NOTCH, reset, userId, linkPlayer, withOptions, apiCall: call } = require('./lib');
const { test } = require('@playwright/test');
const sample = n => JSON.parse(fs.readFileSync(path.resolve(E, '../../../contract/v1', n), 'utf8'));
const shape = v => Array.isArray(v) ? (v.length ? [shape(v[0])] : []) : v && typeof v === 'object'
  ? Object.fromEntries(Object.keys(v).sort().map(k => [k, shape(v[k])])) : typeof v;
const same = (n, real, file) => check(`contract: ${n}`, shape(real), shape(sample(file)));
const job = () => sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, create_date) VALUES ('linked', UUID(), 'p', '{}', UNIX_TIMESTAMP())`);
const ids = r => (r.json && r.json.jobs ? r.json.jobs.map(j => j.id) : []);

test('The API over real HTTP, as the plugin calls it', async () => {
  reset();
  const A = keyOf('CraftLink test A'), B = keyOf('CraftLink test B');

  check('no key is refused', (await call('GET', 'handshake', null)).code, 'no_api_key_in_request');
  same('missing scope', (await call('GET', 'handshake', keyOf('CraftLink test no scope'))).json, 'error.missing-scope.response.json');

  setGuestView('unset');
  try {
    check('a private forum still answers the game server', (await call('GET', 'handshake', A)).status, 200);
  } finally {
    setGuestView('allow');
  }
  await withOptions({ boardActive: '0' }, async () => {
    check('a closed board still answers the game server', (await call('GET', 'handshake', A)).status, 200);
  });

  const handshake = (await call('GET', 'handshake', A)).json;
  same('handshake', handshake, 'handshake.response.json');
  check('the handshake offers every call a server may use', handshake.features, ['batch', 'punishments', 'actions', 'appeals', 'votes']);
  same('link code', (await call('POST', 'link-codes', A, sample('link-codes.request.json'))).json, 'link-codes.response.json');
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  same('already linked', (await call('POST', 'link-codes', A, sample('link-codes.request.json'))).json, 'link-codes.already-linked.response.json');
  same('appeal code, appeals off', (await call('POST', 'appeal-codes', A, sample('appeal-codes.request.json'))).json, 'appeal-codes.off.response.json');
  await withOptions({ mcnCraftlinkAppeals: 1 }, async () => {
    same('appeal code, already linked', (await call('POST', 'appeal-codes', A, sample('appeal-codes.request.json'))).json, 'appeal-codes.linked.response.json');
    same('appeal code', (await call('POST', 'appeal-codes', A, { ...sample('appeal-codes.request.json'), uuid: '00000000-0000-4000-8000-0000000000ff' })).json, 'appeal-codes.response.json');
  });
  same('group report', (await call('POST', 'players/groups', A, sample('players-groups.request.json'))).json, 'players-groups.response.json');
  same('group report, not linked', (await call('POST', 'players/groups', A, { ...sample('players-groups.request.json'), uuid: '00000000-0000-4000-8000-0000000000ff' })).json, 'players-groups.not-linked.response.json');
  same('votes', (await call('POST', 'votes/batch', A, sample('votes-batch.request.json'))).json, 'votes-batch.response.json');
  const batch = (await call('POST', 'players/groups-batch', A, sample('players-groups-batch.request.json'))).json;
  same('group report batch', batch, 'players-groups-batch.response.json');
  check('each player in a batch gets its own result', batch.results.map(r => r.code), [null, 'craftlink_not_linked']);
  check('an empty batch is refused', (await call('POST', 'players/groups-batch', A, { players: [] })).code, 'craftlink_invalid_batch');
  same('status report', (await call('POST', 'servers/status', A, sample('servers-status.request.json'))).json, 'servers-status.response.json');
  // Another instance reported with A's key since the sample's instance last did: two servers share the key.
  const keyIdA = sql("SELECT api_key_id FROM xf_api_key WHERE title='CraftLink test A'");
  sql(`UPDATE xf_mcn_craftlink_server_instance SET report_date = report_date - 10 WHERE api_key_id = ${keyIdA}`);
  sql(`INSERT INTO xf_mcn_craftlink_server_instance (api_key_id, instance_id, report_date) VALUES (${keyIdA}, '0f8e2a4c-6b1d-4e3f-8a7c-9d5b3e1f2a60', UNIX_TIMESTAMP())`);
  const shared = (await call('POST', 'servers/status', A, sample('servers-status.request.json'))).json;
  same('status report, shared key', shared, 'servers-status.shared-key.response.json');
  check('a shared key is reported', shared.shared_key, true);
  same('empty claim', (await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))).json, 'jobs-claim.empty.response.json');
  sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, create_date) VALUES ('linked', '${NOTCH}', 'Notch', '{"forum_user_id":3,"forum_username":"Steve"}', 0)`);
  const claimed = (await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))).json;
  same('claim', claimed, 'jobs-claim.response.json');
  const id = claimed.jobs[0].id;
  same('fail', (await call('POST', `jobs/${id}/fail`, A, sample('job-fail.request.json'))).json, 'job-fail.response.json');
  await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'));
  same('complete', (await call('POST', `jobs/${id}/complete`, A)).json, 'job-complete.response.json');

  // Staff actions, stored as the add-on stores them, for the samples' two punishments.
  sql('DELETE FROM xf_mcn_craftlink_job');
  for (const { type, uuid, name, payload } of sample('jobs-claim.actions.response.json').jobs) {
    sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, create_date) VALUES ('${type}', '${uuid}', '${name}', '${JSON.stringify(payload)}', 0)`);
    sql(`INSERT INTO xf_mcn_craftlink_action (job_id, source, source_id, punishment_type, reason, action, user_id, username, state, create_date, expiry_date)
      VALUES ((SELECT MAX(job_id) FROM xf_mcn_craftlink_job), 'libertybans', ${payload.id}, '${payload.type}', '', '${payload.action}', 1, 'admin', 'pending', UNIX_TIMESTAMP(), UNIX_TIMESTAMP() + 900)`);
  }
  same('status report with actions', (await call('POST', 'servers/status', A, sample('servers-status.actions.request.json'))).json, 'servers-status.response.json');
  check('a claim without types gets no action', ids(await call('POST', 'jobs/claim', A, sample('jobs-claim.request.json'))), []);
  const actions = await call('POST', 'jobs/claim', A, sample('jobs-claim.types.request.json'));
  same('claim with actions', actions.json, 'jobs-claim.actions.response.json');
  check("a lift's empty fields are objects, as the plugin reads them", /"expected":\s*\{\},\s*"changes":\s*\{\}/.test(actions.text), true);
  const [changeJob, liftJob] = ids(actions);
  same('result', (await call('POST', `jobs/${changeJob}/result`, A, sample('jobs-result.request.json'))).json, 'jobs-result.response.json');
  check('a result is taken once', (await call('POST', `jobs/${changeJob}/result`, A, sample('jobs-result.request.json'))).code, 'craftlink_job_not_held');
  check('a result with a warning is taken', (await call('POST', `jobs/${liftJob}/result`, A, sample('jobs-result.warning.request.json'))).status, 200);

  sql('DELETE FROM xf_mcn_craftlink_job');
  for (let i = 0; i < 40; i++) job();
  const [ra, rb] = await Promise.all([call('POST', 'jobs/claim', A, { limit: 50 }), call('POST', 'jobs/claim', B, { limit: 50 })]);
  const got = [...ids(ra), ...ids(rb)];
  check('two servers claiming at once share every job exactly once', [got.length, new Set(got).size], [40, 40]);
  same('complete batch', (await call('POST', 'jobs/complete-batch', A, { ids: got })).json, 'jobs-complete-batch.response.json');
  check("a batch completes only the caller's jobs", Number(sql('SELECT COUNT(*) FROM xf_mcn_craftlink_job')), ids(rb).length);

  // Asked for at once with no row there yet, so both try to add it.
  const lease = sample('punishments-lease.request.json');
  const leases = await Promise.all([call('POST', 'punishments/lease', A, lease),
    call('POST', 'punishments/lease', B, { ...lease, instance_id: '0f8e2a4c-6b1d-4e3f-8a7c-9d5b3e1f2a60' })]);
  check('two servers asking for the lease at once get one grant', leases.map(r => r.json.granted).sort(), [false, true]);
  same('refused lease', leases.find(r => !r.json.granted).json, 'punishments-lease.refused.response.json');
  sql('DELETE FROM xf_mcn_craftlink_punishment_sync');
  same('first lease', (await call('POST', 'punishments/lease', A, lease)).json, 'punishments-lease.first.response.json');
  const punishments = sample('punishments-batch.request.json');
  // The sample ends a full read; without that, a permanent ban sent first stays for the open list.
  await call('POST', 'punishments/batch', A, { ...punishments, punishments: [{ ...punishments.punishments[1], id: 41, lifted: false }], removed: [], cursor: null, history_end: false });
  same('punishments batch', (await call('POST', 'punishments/batch', A, punishments)).json, 'punishments-batch.response.json');
  same('punishments batch without the lease', (await call('POST', 'punishments/batch', B, punishments)).json, 'punishments-batch.lease-not-held.response.json');
  same('renewed lease', (await call('POST', 'punishments/lease', A, lease)).json, 'punishments-lease.response.json');
  const open = (await call('GET', 'punishments/open&source=libertybans&after=0', A)).json;
  same('open punishments', open, 'punishments-open.response.json');
  check('the open list leaves out the lifted ban', open.punishments.map(p => p.id), [41, 42]);

  sql('DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_punishment_sync');
  sql('DELETE FROM xf_mcn_craftlink_job; DELETE FROM xf_mcn_craftlink_server');
});
