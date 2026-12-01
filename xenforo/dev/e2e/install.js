// Checks what installing the add-on creates.
const { sql, check, done } = require('./lib');

const tables = sql("SELECT table_name FROM information_schema.tables WHERE table_schema='xf' AND table_name LIKE 'xf\\_mcn\\_craftlink\\_%' ORDER BY table_name").split('\n');
check('three tables exist', tables, ['xf_mcn_craftlink_job', 'xf_mcn_craftlink_link', 'xf_mcn_craftlink_link_code']);
const uniques = t => sql(`SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema='xf' AND table_name='${t}' AND non_unique=0 ORDER BY index_name`).split('\n');
check('one Minecraft account per forum account and the reverse', uniques('xf_mcn_craftlink_link'), ['minecraft_uuid', 'PRIMARY']);
check('one live code per Minecraft account', uniques('xf_mcn_craftlink_link_code'), ['minecraft_uuid', 'PRIMARY']);
check('code lifetime defaults to 10 minutes', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkCodeLifetime'"), '10');
check('members may unlink by default', sql("SELECT option_value FROM xf_option WHERE option_id='mcnCraftlinkAllowUnlink'"), '1');
check('registered users may link', sql("SELECT permission_value FROM xf_permission_entry WHERE user_group_id=2 AND permission_group_id='mcnCraftlink' AND permission_id='link'"), 'allow');
check('the server scope exists', sql("SELECT COUNT(*) FROM xf_api_scope WHERE api_scope_id='craftlink:server'"), '1');
check('the scope has a phrase', sql("SELECT COUNT(*) FROM xf_phrase WHERE title='api_scope.craftlink_server' AND language_id=0"), '1');
done();
