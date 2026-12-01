// The ACP group sync page: adding, editing and deleting mappings re-applies forum groups, and
// "Resync all linked players" queues a resync job per link.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, acpLogin, acp, userId, phrase, errorLogCount, text } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
const group = title => Number(php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::makeGroup', title));
const secondary = name => sql(`SELECT secondary_group_ids FROM xf_user WHERE username='${name}'`).split(',').filter(Boolean).map(Number).sort((a, b) => a - b);
const runJobs = () => execFileSync('php', ['cmd.php', 'xf:run-jobs'], { cwd: `${D}/www` });

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const vip = group('CL VIP'), donor = group('CL Donor');
  const player = userId('cl_player'), other = userId('cl_other');
  sql('DELETE FROM xf_mcn_craftlink_mapping; DELETE FROM xf_mcn_craftlink_reported');
  sql(`UPDATE xf_user SET secondary_group_ids='' WHERE user_id IN (${player}, ${other})`);
  sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${player}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP()), (${other}, '${JEB}', 'jeb_', UNIX_TIMESTAMP())`);
  sql(`INSERT INTO xf_mcn_craftlink_reported VALUES (${player}, '["vip"]', '[]', UNIX_TIMESTAMP())`);

  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);
    const save = async () => {
      await page.click('.formSubmitRow button[type=submit]');
      await page.waitForLoadState('networkidle');
      await page.waitForTimeout(500);
      runJobs();
    };
    const confirm = async url => {
      await page.goto(url);
      await Promise.all([page.waitForNavigation(), page.click('form[action*="craftlink-groups"] button[type=submit]')]);
      runJobs();
    };

    await page.goto(`${acp}craftlink-groups/`);
    check('the page says when there are no mappings', (await text(page)).includes(phrase('mcn_craftlink_no_mappings')), true);

    await page.goto(`${acp}craftlink-groups/add`);
    await page.check('input[name=source_type][value=group]', { force: true });
    await page.fill('input[name=source_name]', 'VIP');
    await page.check(`input[name="user_group_ids[]"][value="${vip}"]`, { force: true });
    await save();
    check('adding a mapping stores it in lower case', sql('SELECT CONCAT(source_type, \',\', source_name, \',\', user_group_id) FROM xf_mcn_craftlink_mapping'), `group,vip,${vip}`);
    check('adding a mapping gives the forum group to members who hold it', secondary('cl_player'), [vip]);

    await page.goto(`${acp}craftlink-groups/edit&type=group&name=vip`);
    await page.uncheck(`input[name="user_group_ids[]"][value="${vip}"]`, { force: true });
    await page.check(`input[name="user_group_ids[]"][value="${donor}"]`, { force: true });
    await save();
    check('editing a mapping moves members to the new forum group', secondary('cl_player'), [donor]);

    sql("INSERT INTO xf_mcn_craftlink_mapping VALUES ('track', 'staff', 999999)");
    await page.goto(`${acp}craftlink-groups/`);
    const listing = await text(page);
    check('the list shows each mapping', listing.includes('vip') && listing.includes('CL Donor'), true);
    check('the list flags a mapping whose forum group was deleted', listing.includes(phrase('mcn_craftlink_group_missing')), true);
    await page.screenshot({ path: `${D}/shots/acp_groups.png`, fullPage: true });
    sql("DELETE FROM xf_mcn_craftlink_mapping WHERE user_group_id=999999");

    await confirm(`${acp}craftlink-groups/delete&type=group&name=vip`);
    check('deleting a mapping removes it', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_mapping'), '0');
    check('deleting a mapping takes its forum group away from members', secondary('cl_player'), []);

    sql('DELETE FROM xf_mcn_craftlink_job');
    await confirm(`${acp}craftlink-groups/resync`);
    check('resync-all queues one resync job per link', sql("SELECT GROUP_CONCAT(minecraft_uuid ORDER BY minecraft_uuid) FROM xf_mcn_craftlink_job WHERE job_type='resync' AND target_api_key_id=0"), [NOTCH, JEB].sort().join(','));

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql(`UPDATE xf_user SET secondary_group_ids='' WHERE user_id IN (${player}, ${other})`);
    sql('DELETE FROM xf_mcn_craftlink_mapping; DELETE FROM xf_mcn_craftlink_reported; DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_job');
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
