// Deleting a linked forum user must free their Minecraft account and tell the game servers.
const { sql, check, done, keyOf, userId, reset, dev, apiCall: call } = require('./lib');
const UUID = 'bbbbbbbb-0000-4000-8000-000000000001';

(async () => {
  reset();
  dev('makeUser', 'cl_temp');
  const id = userId('cl_temp');
  try {
    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${id}, '${UUID}', 'Temp', UNIX_TIMESTAMP())`);

    dev('deleteUser', 'cl_temp');

    check('the link is removed with the user', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link WHERE minecraft_uuid='${UUID}'`), '0');
    check('the game servers are told', sql(`SELECT CONCAT(job_type, ',', target_api_key_id, ',', minecraft_uuid) FROM xf_mcn_craftlink_job`), `unlinked,0,${UUID}`);
    const payload = sql('SELECT payload FROM xf_mcn_craftlink_job');
    check('the job names the deleted forum account', payload ? JSON.parse(payload) : null, { forum_user_id: Number(id), forum_username: 'cl_temp' });
    const r = await call('POST', 'link-codes', keyOf('CraftLink test A'), { uuid: UUID, name: 'Temp' });
    check('the Minecraft account can be linked again', r.status, 200);
  } finally {
    dev('deleteUser', 'cl_temp');
    sql(`DELETE FROM xf_mcn_craftlink_link WHERE minecraft_uuid='${UUID}'`);
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
