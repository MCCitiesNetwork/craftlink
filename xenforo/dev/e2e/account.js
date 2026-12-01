// The account page: shows the link, and lets a member unlink when the option allows it.
const { sql, check, done, launch, pub, userId, phrase, errorLogCount, text, openPage, login, shots, NOTCH, reset, withOptions, linkPlayer } = require('./lib');
const linkNotch = () => linkPlayer(userId('cl_player'), NOTCH, 'Notch');
const accountPage = `${pub}account/minecraft/`;

(async () => {
  reset();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await login(page, 'cl_player');

    await page.goto(accountPage);
    check('an unlinked member is told how to link', (await text(page)).includes(phrase('mcn_craftlink_not_linked')), true);
    check('the account menu links to the page', await page.locator('.p-body a[href*="account/minecraft"]').count() > 0, true);

    linkNotch();
    await page.goto(accountPage);
    check('a linked member sees their Minecraft name', (await text(page)).includes('Notch'), true);
    check('the Unlink button is shown', await page.locator('.p-body a[href*="account/minecraft/unlink"]').count(), 1);
    await shots(page, 'account', accountPage, 'cl_player');

    await page.goto(`${accountPage}unlink`);
    await Promise.all([page.waitForNavigation(), page.click('.p-body button[type=submit]')]);
    check('unlinking removes the link', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_link'), '0');
    check('unlinking queues one unlinked job for any server',
      sql('SELECT CONCAT(job_type, \',\', target_api_key_id, \',\', minecraft_uuid) FROM xf_mcn_craftlink_job'), `unlinked,0,${NOTCH}`);

    linkNotch();
    await withOptions({ mcnCraftlinkAllowUnlink: '0' }, async () => {
      await page.goto(accountPage);
      check('no Unlink button when unlinking is off', await page.locator('.p-body a[href*="account/minecraft/unlink"]').count(), 0);
      const token = await page.getAttribute('html', 'data-csrf');
      const r = await page.request.post(`${accountPage}unlink`, { form: { _xfToken: token } });
      check('a direct unlink request is refused when unlinking is off', r.status(), 403);
      check('the link is kept', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_link'), '1');
    });

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
