// Deleting a linked forum user must free their Minecraft account and tell the game servers.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, apiCall: call, keyOf, userId } = require('./lib');
const UUID = 'bbbbbbbb-0000-4000-8000-000000000001';

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::makeUser', 'cl_temp');
  const id = userId('cl_temp');
  try {
    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${id}, '${UUID}', 'Temp', UNIX_TIMESTAMP())`);

    php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteUser', 'cl_temp');

    check('the link is removed with the user', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link WHERE minecraft_uuid='${UUID}'`), '0');
    check('the game servers are told', sql(`SELECT CONCAT(job_type, ',', target_api_key_id, ',', minecraft_uuid) FROM xf_mcn_craftlink_job`), `unlinked,0,${UUID}`);
    const payload = sql('SELECT payload FROM xf_mcn_craftlink_job');
    check('the job names the deleted forum account', payload ? JSON.parse(payload) : null, { forum_user_id: Number(id), forum_username: 'cl_temp' });
    const r = await call('POST', 'link-codes', keyOf('CraftLink test A'), { uuid: UUID, name: 'Temp' });
    check('the Minecraft account can be linked again', r.status, 200);
  } finally {
    php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteUser', 'cl_temp');
    sql(`DELETE FROM xf_mcn_craftlink_link WHERE minecraft_uuid='${UUID}'`);
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
