// The ACP user editor's Minecraft account section: link, unlink, and validation.
const { D, sql, check, launch, acp, userId, errorLogCount, openPage, acpLogin, NOTCH, JEB, reset, submitForm, linkPlayer, shows } = require('./lib');
const { test } = require('@playwright/test');
const jobs = () => sql('SELECT GROUP_CONCAT(CONCAT(job_type, \',\', target_api_key_id) ORDER BY job_id SEPARATOR \' | \') FROM xf_mcn_craftlink_job');
const linkOf = id => sql(`SELECT CONCAT(minecraft_uuid, ',', minecraft_name) FROM xf_mcn_craftlink_link WHERE user_id=${id}`);

test('The ACP user editor\'s Minecraft account section', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const other = userId('cl_other');
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);
    const edit = () => page.goto(`${acp}users/${other}/edit`);
    const save = async (uuid, name) => {
      await edit();
      await page.fill('input[name=mcn_craftlink_uuid]', uuid);
      await page.fill('input[name=mcn_craftlink_name]', name);
      await submitForm(page, 'form:has(input[name=mcn_craftlink_uuid])');
    };

    await edit();
    check('the Minecraft account fields exist', await page.locator('input[name=mcn_craftlink_uuid]').count(), 1);
    await page.screenshot({ path: `${D}/shots/acp_user_edit.png`, fullPage: true });

    await save(JEB, 'jeb_');
    check('saving links the account', linkOf(other), `${JEB},jeb_`);
    check('an admin link queues a linked job for any server', jobs(), 'linked,0');

    await save(JEB, 'jeb_');
    check('saving the same values queues nothing', jobs(), 'linked,0');

    await save(JEB, 'jeb_renamed');
    check('a new name for the same account renames it', linkOf(other), `${JEB},jeb_renamed`);
    check('a rename is not a relink, so it queues nothing', jobs(), 'linked,0');

    await save('', '');
    check('clearing both fields unlinks', linkOf(other), '');
    check('unlinking queues an unlinked job', jobs(), 'linked,0 | unlinked,0');

    await save('nope', 'jeb_');
    check('an invalid UUID is refused', await shows(page, 'mcn_craftlink_invalid_uuid'), true);
    check('nothing changed after the invalid UUID', linkOf(other), '');

    linkPlayer(userId('cl_player'), NOTCH, 'Notch');
    await save(NOTCH, 'Notch');
    check('a UUID linked to someone else is refused', await shows(page, 'mcn_craftlink_already_linked_other'), true);
    check('no job was queued for refused saves', jobs(), 'linked,0 | unlinked,0');

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
});
