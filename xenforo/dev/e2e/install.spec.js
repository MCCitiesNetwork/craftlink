// Checks what installing the add-on creates.
const { sql, check } = require('./lib');
const { test } = require('@playwright/test');

test('Checks what installing the add-on creates', () => {
  const tables = sql("SELECT table_name FROM information_schema.tables WHERE table_schema='xf' AND table_name LIKE 'xf\\_mcn\\_craftlink\\_%' ORDER BY table_name").split('\n');
  check('seven tables exist', tables, ['xf_mcn_craftlink_job', 'xf_mcn_craftlink_link', 'xf_mcn_craftlink_link_code', 'xf_mcn_craftlink_mapping', 'xf_mcn_craftlink_reported', 'xf_mcn_craftlink_server', 'xf_mcn_craftlink_server_instance']);
  const columns = t => sql(`SELECT column_name FROM information_schema.columns WHERE table_schema='xf' AND table_name='${t}' ORDER BY ordinal_position`).split('\n');
  check('reported groups and tracks, and the groups applied from them, are stored per user', columns('xf_mcn_craftlink_reported'), ['user_id', 'minecraft_groups', 'minecraft_tracks', 'applied_group_ids']);
  check('a mapping is a source and a forum group', columns('xf_mcn_craftlink_mapping'), ['source_type', 'source_name', 'user_group_id']);
  const uniques = t => sql(`SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema='xf' AND table_name='${t}' AND non_unique=0 ORDER BY index_name`).split('\n');
  check('one Minecraft account per forum account and the reverse', uniques('xf_mcn_craftlink_link'), ['minecraft_uuid', 'PRIMARY']);
  check('one live code per Minecraft account', uniques('xf_mcn_craftlink_link_code'), ['minecraft_uuid', 'PRIMARY']);
  check('code lifetime defaults to 10 minutes', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkCodeLifetime'"), '10');
  check('members may unlink by default', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkAllowUnlink'"), '1');
  check('registered users may link', sql("SELECT permission_value FROM xf_permission_entry WHERE user_group_id=2 AND permission_group_id='mcnCraftlink' AND permission_id='link'"), 'allow');
  check('the server scope exists', sql("SELECT COUNT(*) FROM xf_api_scope WHERE api_scope_id='craftlink:server'"), '1');
  check('the scope has a phrase', sql("SELECT COUNT(*) FROM xf_phrase WHERE title='api_scope.craftlink_server' AND language_id=0"), '1');
});
