// The account page: shows the link, and lets a member unlink when the option allows it.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, login, pub, userId, phrase, errorLogCount, text, shots } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const setAllowUnlink = value => php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', 'mcnCraftlinkAllowUnlink', value);
const linkPlayer = () => sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_player')}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP())`);
const accountPage = `${pub}account/minecraft/`;

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await login(page, 'cl_player');

    await page.goto(accountPage);
    check('an unlinked member is told how to link', (await text(page)).includes(phrase('mcn_craftlink_not_linked')), true);
    check('the account menu links to the page', await page.locator('.p-body a[href*="account/minecraft"]').count() > 0, true);

    linkPlayer();
    await page.goto(accountPage);
    check('a linked member sees their Minecraft name', (await text(page)).includes('Notch'), true);
    check('the Unlink button is shown', await page.locator('.p-body a[href*="account/minecraft/unlink"]').count(), 1);
    await shots(page, 'account', accountPage, 'cl_player');

    await page.goto(`${accountPage}unlink`);
    await Promise.all([page.waitForNavigation(), page.click('.p-body button[type=submit]')]);
    check('unlinking removes the link', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_link'), '0');
    check('unlinking queues one unlinked job for any server',
      sql('SELECT CONCAT(job_type, \',\', target_api_key_id, \',\', minecraft_uuid) FROM xf_mcn_craftlink_job'), `unlinked,0,${NOTCH}`);

    linkPlayer();
    setAllowUnlink('0');
    try {
      await page.goto(accountPage);
      check('no Unlink button when unlinking is off', await page.locator('.p-body a[href*="account/minecraft/unlink"]').count(), 0);
      const token = await page.getAttribute('html', 'data-csrf');
      const r = await page.request.post(`${accountPage}unlink`, { form: { _xfToken: token } });
      check('a direct unlink request is refused when unlinking is off', r.status(), 403);
      check('the link is kept', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_link'), '1');
    } finally {
      setAllowUnlink('1');
    }

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
