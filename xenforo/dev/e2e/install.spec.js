// Checks what installing the add-on creates.
const { sql, check } = require('./lib');
const { test } = require('@playwright/test');

test('Checks what installing the add-on creates', () => {
  const tables = sql("SELECT table_name FROM information_schema.tables WHERE table_schema='xf' AND table_name LIKE 'xf\\_mcn\\_craftlink\\_%' ORDER BY table_name").split('\n');
  check('eighteen tables exist', tables, ['xf_mcn_craftlink_action', 'xf_mcn_craftlink_appeal', 'xf_mcn_craftlink_appeal_code', 'xf_mcn_craftlink_appeal_message', 'xf_mcn_craftlink_appeal_vote', 'xf_mcn_craftlink_code_attempt', 'xf_mcn_craftlink_job', 'xf_mcn_craftlink_link', 'xf_mcn_craftlink_link_code', 'xf_mcn_craftlink_mapping', 'xf_mcn_craftlink_punishment', 'xf_mcn_craftlink_punishment_sync', 'xf_mcn_craftlink_reported', 'xf_mcn_craftlink_server', 'xf_mcn_craftlink_server_instance', 'xf_mcn_craftlink_vote', 'xf_mcn_craftlink_voter', 'xf_mcn_craftlink_vote_total']);
  const columns = t => sql(`SELECT column_name FROM information_schema.columns WHERE table_schema='xf' AND table_name='${t}' ORDER BY ordinal_position`).split('\n');
  check('reported groups and tracks, and the groups applied from them, are stored per user', columns('xf_mcn_craftlink_reported'), ['user_id', 'minecraft_groups', 'minecraft_tracks', 'applied_group_ids']);
  check('a mapping is a source and a forum group', columns('xf_mcn_craftlink_mapping'), ['source_type', 'source_name', 'user_group_id']);
  const uniques = t => sql(`SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema='xf' AND table_name='${t}' AND non_unique=0 ORDER BY index_name`).split('\n');
  check('one Minecraft account per forum account and the reverse', uniques('xf_mcn_craftlink_link'), ['minecraft_uuid', 'PRIMARY']);
  check('one live code per Minecraft account', uniques('xf_mcn_craftlink_link_code'), ['minecraft_uuid', 'PRIMARY']);
  check('one row per punishment of a source', uniques('xf_mcn_craftlink_punishment'), ['PRIMARY', 'source_source_id']);
  for (const [id, from] of [['viewPunishments', 'viewWarning'], ['viewPunishmentStaff', 'viewWarning'], ['viewDeportedNotice', 'view'], ['viewVotes', 'view']]) {
    // Only that nobody was left out: the other tests give these permissions to users of their own.
    check(`everyone with ${from} got ${id}`,
      sql(`SELECT COUNT(*) FROM xf_permission_entry w LEFT JOIN xf_permission_entry p ON p.user_group_id=w.user_group_id AND p.user_id=w.user_id AND p.permission_group_id='mcnCraftlink' AND p.permission_id='${id}' AND p.permission_value='allow' WHERE w.permission_group_id='general' AND w.permission_id='${from}' AND w.permission_value='allow' AND p.permission_id IS NULL`), '0');
  }
  check('the permissions are offered when appointing a moderator',
    sql("SELECT g.is_moderator FROM xf_permission p JOIN xf_permission_interface_group g USING (interface_group_id) WHERE p.permission_id='viewPunishments'"), '1');
  for (const [table, names] of [['punishment', ['lifted_by_user_id', 'lifted_by_username']], ['server', ['actions']], ['link_code', ['for_appeal']]]) {
    const has = columns(`xf_mcn_craftlink_${table}`);
    check(`${table} has its columns for actions and appeals`, names.filter(n => !has.includes(n)), []);
  }
  const staff = ['changePunishmentEnd', 'changePunishmentReason', 'handleAppeals', 'liftPunishments'];
  const list = staff.map(p => `'${p}'`).join(',');
  check('the action and appeal permissions are offered to moderators',
    sql(`SELECT permission_id FROM xf_permission WHERE permission_group_id='mcnCraftlink' AND interface_group_id='mcnCraftlinkModerator' AND permission_id IN (${list}) ORDER BY permission_id`).split('\n'), staff);
  check('no group was given them', sql(`SELECT COUNT(*) FROM xf_permission_entry WHERE permission_group_id='mcnCraftlink' AND permission_id IN (${list}) AND user_group_id > 0`), '0');
  check('appeals are off by default', sql("SELECT default_value FROM xf_option WHERE option_id='mcnCraftlinkAppeals'"), '0');
  check('appealing again takes 14 days by default', sql("SELECT default_value FROM xf_option WHERE option_id='mcnCraftlinkAppealCooldown'"), '14');
  check('code lifetime defaults to 10 minutes', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkCodeLifetime'"), '10');
  check('members may unlink by default', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkAllowUnlink'"), '1');
  check('registered users may link', sql("SELECT permission_value FROM xf_permission_entry WHERE user_group_id=2 AND permission_group_id='mcnCraftlink' AND permission_id='link'"), 'allow');
  const scopes = ['craftlink:appeals', 'craftlink:appeals_decide', 'craftlink:server'];
  check('the scopes exist', sql("SELECT api_scope_id FROM xf_api_scope WHERE api_scope_id LIKE 'craftlink:%' ORDER BY api_scope_id").split('\n'), scopes);
  check('each has a phrase', sql(`SELECT COUNT(*) FROM xf_phrase WHERE language_id=0 AND title IN (${scopes.map(s => `'api_scope.${s.replace(':', '_')}'`).join()})`), '3');
});
