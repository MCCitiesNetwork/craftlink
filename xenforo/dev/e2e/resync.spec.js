// Resyncing one player's groups: a button on the member's own account page, and an item in the
// moderator tools on their profile.
const { sql, check, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, reset, linkPlayer, shows, jobs, postWithToken } = require('./lib');
const { test } = require('@playwright/test');
const accountPage = `${pub}account/minecraft/`;
const profile = name => `${pub}members/${userId(name)}/`;
const resyncButton = '.p-body a[href*="account/minecraft/resync"]';
const resyncItem = '.p-body a.menu-linkRow[href*="minecraft-resync"]';
// Clicks something that posts and stays on the page, and waits for the reply to be shown: XenForo's
// flash message on success, its error overlay on a refusal.
const pressAndWait = async (page, selector, postPath) => {
  await Promise.all([
    page.waitForResponse(r => r.request().method() === 'POST' && r.url().includes(postPath)),
    page.click(selector),
  ]);
  await page.waitForSelector('.flashMessage.is-active, .overlay-container.is-active .blockMessage');
};

test('Resyncing one player from the account page and the profile', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await login(page, 'cl_player');

    await page.goto(accountPage);
    check('no Resync button before linking', await page.locator(resyncButton).count(), 0);
    await postWithToken(page, `${accountPage}resync`);
    check('an unlinked member queues nothing', jobs(), '');

    linkPlayer(userId('cl_player'), NOTCH, 'Notch');
    await page.goto(accountPage);
    check('a linked member sees the Resync button', await page.locator(resyncButton).count(), 1);
    await shots(page, 'resync_account', accountPage, 'cl_player');

    await page.goto(accountPage);
    await pressAndWait(page, resyncButton, 'account/minecraft/resync');
    check('the member is told their groups will update', await shows(page, 'mcn_craftlink_resync_queued'), true);
    check('pressing it queues one resync for any server', jobs(), `resync,0,${NOTCH}`);

    // A fresh page, so the first press's flash message is gone.
    await page.goto(accountPage);
    await pressAndWait(page, resyncButton, 'account/minecraft/resync');
    check('pressing again at once is turned away as flooding', await page.locator('.overlay-container.is-active').count(), 1);
    check('and queues nothing more', jobs(), `resync,0,${NOTCH}`);

    await page.goto(profile('cl_player'));
    check('a member without moderator rights has no Resync item', await page.locator(resyncItem).count(), 0);
    sql('DELETE FROM xf_mcn_craftlink_job');
    const refused = await postWithToken(page, `${profile('cl_player')}minecraft-resync`);
    check('a direct request from a member is refused', refused.status(), 403);
    check('the refused request queues nothing', jobs(), '');

    const admin = await openPage(browser);
    await login(admin, 'admin');
    await admin.goto(profile('cl_other'));
    check('no Resync item for a member who has not linked', await admin.locator(resyncItem).count(), 0);

    await admin.goto(profile('cl_player'));
    check('a moderator sees the Resync item', await admin.locator(resyncItem).count(), 1);
    await admin.click('.p-body .menuTrigger:has-text("Moderator tools")');
    // An open menu is moved out of .p-body, to the end of the page.
    await admin.click('.menu.is-active a[href*="minecraft-resync"]');
    await admin.waitForSelector('.overlay-container.is-active form');
    await pressAndWait(admin, '.overlay-container.is-active form button[type=submit]', 'minecraft-resync');
    check('the moderator is told the groups will update', await shows(admin, 'mcn_craftlink_resync_queued'), true);
    check('the moderator queued one resync for the member', jobs(), `resync,0,${NOTCH}`);

    check('no JavaScript errors', [...page.errors, ...admin.errors], []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
});
