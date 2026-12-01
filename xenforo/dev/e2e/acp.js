// The ACP user editor's Minecraft account section: link, unlink, and validation.
const { execFileSync } = require('child_process');
const { sql, check, done, D, E, launch, openPage, acpLogin, acp, userId, phrase, errorLogCount, text } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
const jobs = () => sql('SELECT GROUP_CONCAT(CONCAT(job_type, \',\', target_api_key_id) ORDER BY job_id SEPARATOR \' | \') FROM xf_mcn_craftlink_job');
const linkOf = id => sql(`SELECT CONCAT(minecraft_uuid, ',', minecraft_name) FROM xf_mcn_craftlink_link WHERE user_id=${id}`);

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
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
      await page.click('.formSubmitRow button[type=submit]');
      await page.waitForLoadState('networkidle');
      await page.waitForTimeout(500);
    };

    await edit();
    check('the Minecraft account fields exist', await page.locator('input[name=mcn_craftlink_uuid]').count(), 1);
    await page.screenshot({ path: `${D}/shots/acp_user_edit.png`, fullPage: true });

    await save(JEB, 'jeb_');
    check('saving links the account', linkOf(other), `${JEB},jeb_`);
    check('an admin link queues a linked job for any server', jobs(), 'linked,0');

    await save(JEB, 'jeb_');
    check('saving the same values queues nothing', jobs(), 'linked,0');

    await save('', '');
    check('clearing both fields unlinks', linkOf(other), '');
    check('unlinking queues an unlinked job', jobs(), 'linked,0 | unlinked,0');

    await save('nope', 'jeb_');
    check('an invalid UUID is refused', (await text(page)).includes(phrase('mcn_craftlink_invalid_uuid')), true);
    check('nothing changed after the invalid UUID', linkOf(other), '');

    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_player')}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP())`);
    await save(NOTCH, 'Notch');
    check('a UUID linked to someone else is refused', (await text(page)).includes(phrase('mcn_craftlink_already_linked_other')), true);
    check('no job was queued for refused saves', jobs(), 'linked,0 | unlinked,0');

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
