// The ACP group sync page: adding, editing and deleting mappings re-applies forum groups, and
// "Resync all linked players" queues a resync job per link.
const { execFileSync } = require('child_process');
const { D, sql, check, launch, acp, userId, phrase, errorLogCount, text, openPage, acpLogin, NOTCH, JEB, reset, group, secondary, submitForm, linkPlayer, shows } = require('./lib');
const { test } = require('@playwright/test');
const runJobs = () => execFileSync('php', ['cmd.php', 'xf:run-jobs'], { cwd: `${D}/www` });

test('The ACP group sync page', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const vip = group('CL VIP'), donor = group('CL Donor');
  const player = userId('cl_player'), other = userId('cl_other');
  sql('DELETE FROM xf_mcn_craftlink_mapping; DELETE FROM xf_mcn_craftlink_reported');
  sql(`UPDATE xf_user SET secondary_group_ids='' WHERE user_id IN (${player}, ${other})`);
  linkPlayer(player, NOTCH, 'Notch');
  linkPlayer(other, JEB, 'jeb_');
  sql(`INSERT INTO xf_mcn_craftlink_reported (user_id, minecraft_groups, minecraft_tracks, applied_group_ids) VALUES (${player}, '["vip"]', '[]', '[]')`);

  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);
    const save = async () => {
      await submitForm(page, 'form[action*="craftlink-groups/save"]');
      runJobs();
    };
    const confirm = async url => {
      await page.goto(url);
      await Promise.all([page.waitForNavigation(), page.click('form[action*="craftlink-groups"] button[type=submit]')]);
      runJobs();
    };

    await page.goto(`${acp}craftlink-groups/`);
    check('the page says when there are no mappings', await shows(page, 'mcn_craftlink_no_mappings'), true);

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

    sql("INSERT INTO xf_mcn_craftlink_mapping (source_type, source_name, user_group_id) VALUES ('track', 'staff', 999999)");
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
    const resyncs = () => sql("SELECT GROUP_CONCAT(minecraft_uuid ORDER BY minecraft_uuid) FROM xf_mcn_craftlink_job WHERE job_type='resync' AND target_api_key_id=0");
    check('resync-all queues one resync job per link', resyncs(), [NOTCH, JEB].sort().join(','));
    await confirm(`${acp}craftlink-groups/resync`);
    check('resyncing again replaces the waiting jobs instead of doubling them', resyncs(), [NOTCH, JEB].sort().join(','));

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql(`UPDATE xf_user SET secondary_group_ids='' WHERE user_id IN (${player}, ${other})`);
    sql('DELETE FROM xf_mcn_craftlink_mapping; DELETE FROM xf_mcn_craftlink_reported; DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_job');
  }
});
