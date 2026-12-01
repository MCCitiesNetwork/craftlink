// The group report endpoint and the rules for applying mapped forum groups.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, apiCall: call, keyOf, userId } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const group = title => Number(php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::makeGroup', title));
const secondary = name => sql(`SELECT secondary_group_ids FROM xf_user WHERE username='${name}'`).split(',').filter(Boolean).map(Number).sort((a, b) => a - b);
const sorted = ids => [...ids].sort((a, b) => a - b);
const map = (type, source, groupId) => sql(`INSERT INTO xf_mcn_craftlink_mapping VALUES ('${type}', '${source}', ${groupId})`);

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const A = keyOf('CraftLink test A');
  const vip = group('CL VIP'), donor = group('CL Donor'), staff = group('CL Staff'), unmapped = group('CL Unmapped');
  const player = userId('cl_player');
  sql('DELETE FROM xf_mcn_craftlink_mapping; DELETE FROM xf_mcn_craftlink_reported');
  sql(`UPDATE xf_user SET user_group_id=2, secondary_group_ids='' WHERE user_id=${player}`);
  map('group', 'vip', vip); map('group', 'staff', staff); map('track', 'donor', donor);
  map('group', 'default', 2); // the primary group: never added as a secondary group
  let r;

  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'Notch', groups: ['vip'], tracks: [] });
  check('a player who is not linked is refused and nothing is stored', [r.status, r.code, sql('SELECT COUNT(*) FROM xf_mcn_craftlink_reported')], [404, 'craftlink_not_linked', '0']);

  sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${player}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP())`);
  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'Notch', groups: ['default', 'vip'], tracks: [] });
  check('a report is applied', [r.status, r.json], [200, { success: true }]);
  check('mapped groups are added, but never the primary group', secondary('cl_player'), [vip]);
  check('the report is stored', JSON.parse(sql(`SELECT minecraft_groups FROM xf_mcn_craftlink_reported WHERE user_id=${player}`)), ['default', 'vip']);

  sql(`UPDATE xf_user SET secondary_group_ids='${sorted([vip, staff, unmapped]).join(',')}' WHERE user_id=${player}`);
  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'Notch', groups: ['default'], tracks: [] });
  check('lost and hand-added mapped groups are removed; unmapped ones stay', secondary('cl_player'), [unmapped]);

  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'Notch', groups: ['default'], tracks: ['donor'] });
  check('a track mapping applies', secondary('cl_player'), sorted([unmapped, donor]));

  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'Notch', groups: ['VIP'], tracks: ['donor'] });
  check('group names match whatever their case', secondary('cl_player'), sorted([unmapped, donor, vip]));

  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'Notch_2', groups: ['vip'], tracks: ['donor'] });
  check('a new name is stored', sql(`SELECT minecraft_name FROM xf_mcn_craftlink_link WHERE user_id=${player}`), 'Notch_2');
  r = await call('POST', 'players/groups', A, { uuid: NOTCH, groups: ['vip'], tracks: ['donor'] });
  check('no name keeps the stored one', [r.status, sql(`SELECT minecraft_name FROM xf_mcn_craftlink_link WHERE user_id=${player}`)], [200, 'Notch_2']);

  r = await call('POST', 'players/groups', A, { uuid: NOTCH, groups: 'vip', tracks: [] });
  check('groups that are not a list are refused', [r.status, r.code], [400, 'craftlink_invalid_groups']);
  r = await call('POST', 'players/groups', A, { uuid: 'nope', groups: [], tracks: [] });
  check('an invalid uuid is refused', [r.status, r.code], [400, 'craftlink_invalid_uuid']);
  r = await call('POST', 'players/groups', A, { uuid: NOTCH, name: 'bad name', groups: [], tracks: [] });
  check('an invalid name is refused', [r.status, r.code], [400, 'craftlink_invalid_name']);

  php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::unlink', 'cl_player');
  check('unlinking removes every mapped group and keeps the rest', secondary('cl_player'), [unmapped]);
  check('unlinking forgets the reported groups', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_reported WHERE user_id=${player}`), '0');

  sql(`UPDATE xf_user SET secondary_group_ids='' WHERE user_id=${player}`);
  sql('DELETE FROM xf_mcn_craftlink_mapping');
  done();
})().catch(e => { console.error(e); process.exit(2); });
