// Checks the job queue endpoints: claiming, leases, completing, failing, and cleanup.
const { sql, php, check, done, keyOf, idOf, reset, apiCall: call } = require('./lib');
const job = (type, target = 0, created = 'UNIX_TIMESTAMP()') => sql(`INSERT INTO xf_mcn_craftlink_job (job_type, minecraft_uuid, minecraft_name, payload, target_api_key_id, create_date) VALUES ('${type}', UUID(), 'p', '{"forum_user_id":1,"forum_username":"admin"}', ${target}, ${created}); SELECT LAST_INSERT_ID();`);
const ids = r => (r.json && r.json.jobs ? r.json.jobs.map(j => j.id) : [r.status, r.text.slice(0, 200)]).sort((a, b) => a - b);

(async () => {
  reset();
  const A = keyOf('CraftLink test A'), B = keyOf('CraftLink test B');
  const aId = idOf('CraftLink test A'), bId = idOf('CraftLink test B');
  const any = +job('linked'), forB = +job('linked', bId), forA = +job('unlinked', aId);
  let r;

  r = await call('POST', 'jobs/claim', A, { limit: 20 });
  check('A gets untargeted jobs and its own, not B\'s', [r.status, ids(r)], [200, [any, forA]]);
  check('the lease is 60 seconds', r.json && r.json.lease_seconds, 60);
  check('a job has the contract shape', r.json && r.json.jobs && r.json.jobs[0] && Object.keys(r.json.jobs[0]).sort(), ['id', 'name', 'payload', 'type', 'uuid']);
  check('the payload is an object', r.json && r.json.jobs && r.json.jobs[0] && r.json.jobs[0].payload, { forum_user_id: 1, forum_username: 'admin' });
  check('A now holds them', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE claimed_by=${aId} AND claimed_until > UNIX_TIMESTAMP() + 50`), '2');

  r = await call('POST', 'jobs/claim', B, { limit: 20 });
  check('B gets only its own job while A holds the rest', ids(r), [forB]);

  r = await call('POST', `jobs/${any}/complete`, A);
  check('completing deletes the job', [r.status, r.json, sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE job_id=${any}`)], [200, { success: true }, '0']);
  r = await call('POST', `jobs/${forA}/complete`, B);
  check('a job another key holds cannot be completed', [r.status, r.code], [404, 'craftlink_job_not_held']);

  r = await call('POST', `jobs/${forA}/fail`, A, { reason: 'boom' });
  check('failing releases the job and counts the attempt', [r.status, sql(`SELECT CONCAT(attempts, ',', claimed_until) FROM xf_mcn_craftlink_job WHERE job_id=${forA}`)], [200, '1,0']);
  r = await call('POST', 'jobs/claim', A, { limit: 20 });
  check('a released job can be claimed again', ids(r), [forA]);

  sql(`UPDATE xf_mcn_craftlink_job SET attempts=9 WHERE job_id=${forA}`);
  await call('POST', `jobs/${forA}/fail`, A, { reason: 'boom' });
  check('the tenth failure marks the job failed', sql(`SELECT failed FROM xf_mcn_craftlink_job WHERE job_id=${forA}`), '1');
  check('a failed job is logged', Number(sql("SELECT COUNT(*) FROM xf_error_log WHERE message LIKE 'CraftLink%boom%'")) >= 1, true);
  r = await call('POST', 'jobs/claim', A, { limit: 20 });
  check('a failed job is never claimed', ids(r), []);

  sql(`UPDATE xf_mcn_craftlink_job SET claimed_until=UNIX_TIMESTAMP()-1 WHERE job_id=${forB}`);
  r = await call('POST', `jobs/${forB}/complete`, B);
  check('a server may still complete a job after its lease ran out', [r.status, sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_job WHERE job_id=${forB}`)], [200, '0']);
  const forB2 = +job('linked', bId);
  sql(`UPDATE xf_mcn_craftlink_job SET claimed_by=${aId}, claimed_until=UNIX_TIMESTAMP()-1 WHERE job_id=${forB2}`);
  r = await call('POST', 'jobs/claim', B, { limit: 20 });
  check('an expired lease can be claimed again', ids(r), [forB2]);
  r = await call('POST', `jobs/${forB2}/complete`, A);
  check('the old holder cannot complete a job someone re-claimed', [r.status, r.code], [404, 'craftlink_job_not_held']);

  sql('DELETE FROM xf_mcn_craftlink_job');
  for (let i = 0; i < 60; i++) job('linked');
  r = await call('POST', 'jobs/claim', A, { limit: 999 });
  check('the limit is capped at 50', r.json && r.json.jobs && r.json.jobs.length, 50);
  r = await call('POST', 'jobs/claim', A, {});
  check('no limit claims the remaining 10 (default 20)', r.json && r.json.jobs && r.json.jobs.length, 10);

  sql('DELETE FROM xf_mcn_craftlink_job');
  for (let i = 0; i < 40; i++) job('linked');
  const [ra, rb] = await Promise.all([call('POST', 'jobs/claim', A, { limit: 50 }), call('POST', 'jobs/claim', B, { limit: 50 })]);
  const got = [...ids(ra), ...ids(rb)];
  check('two servers claiming at once share every job exactly once', [got.length, new Set(got).size], [40, 40]);

  sql("INSERT INTO xf_mcn_craftlink_link_code (code, minecraft_uuid, minecraft_name, api_key_id, expiry_date) VALUES ('expired000000000000000000000000x', UUID(), 'p', 0, UNIX_TIMESTAMP()-1)");
  sql("INSERT INTO xf_mcn_craftlink_link_code (code, minecraft_uuid, minecraft_name, api_key_id, expiry_date) VALUES ('live00000000000000000000000000xx', UUID(), 'p', 0, UNIX_TIMESTAMP()+600)");
  const oldFailed = +job('linked', 0, 'UNIX_TIMESTAMP()-31*86400');
  sql(`UPDATE xf_mcn_craftlink_job SET failed=1 WHERE job_id=${oldFailed}`);
  const newFailed = +job('linked');
  sql(`UPDATE xf_mcn_craftlink_job SET failed=1 WHERE job_id=${newFailed}`);
  php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Cron\\CleanUp::run');
  check('cleanup removes only expired codes', sql('SELECT code FROM xf_mcn_craftlink_link_code'), 'live00000000000000000000000000xx');
  check('cleanup removes only failed jobs older than 30 days', sql('SELECT job_id FROM xf_mcn_craftlink_job WHERE failed=1 ORDER BY job_id'), String(newFailed));
  done();
})().catch(e => { console.error(e); process.exit(2); });
