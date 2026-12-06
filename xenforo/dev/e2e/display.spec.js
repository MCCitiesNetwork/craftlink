// The Minecraft name and head beside posts, on profiles and in hover cards, and the image source option.
const { D, sql, check, launch, pub, userId, phrase, errorLogCount, text, openPage, login, shots, NOTCH, reset, dev, withOptions, linkPlayer } = require('./lib');
const { test } = require('@playwright/test');
const NOTCH_HEX = NOTCH.replace(/-/g, '');

test('The Minecraft name and head beside posts, on profiles and in hover cards, and the image source option', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const player = userId('cl_player'), other = userId('cl_other');
  linkPlayer(player, NOTCH, 'Notch');
  const threadId = dev('makeThread', 'cl_player', 'CraftLink display test');
  const threadUrl = `${pub}threads/${threadId}/`;
  const browser = await launch();
  try {
    const page = await openPage(browser);
    const heads = async scope => page.$$eval(`${scope} img.mcnCraftlinkPlayer-head`, imgs => imgs.map(i => i.getAttribute('src')));

    await page.goto(threadUrl);
    check('the post shows the Minecraft name', (await page.textContent('.message-userDetails')).includes('Notch'), true);
    check('the post shows the head from mc-heads.net', await heads('.message-userDetails'), [`https://mc-heads.net/avatar/${NOTCH_HEX}/40`]);
    check('the head image loads', await page.waitForFunction(() => {
      const imgs = [...document.querySelectorAll('img.mcnCraftlinkPlayer-head')];
      return imgs.length > 0 && imgs.every(i => i.complete && i.naturalWidth > 0);
    }, null, { timeout: 15000 }).then(() => true, () => false), true);
    // Logged in, so the dark screenshot uses the member's dark style.
    const member = await openPage(browser);
    await login(member, 'cl_player');
    await shots(member, 'display_thread', threadUrl, 'cl_player');
    await member.close();

    await page.goto(`${pub}members/${player}/`);
    check('the profile shows the name and a larger head', [(await page.textContent('.memberHeader')).includes('Notch'), await heads('.memberHeader')],
      [true, [`https://mc-heads.net/avatar/${NOTCH_HEX}/48`]]);
    await page.waitForLoadState('networkidle');
    await page.screenshot({ path: `${D}/shots/display_profile.png`, fullPage: true });

    await page.goto(`${pub}members/${player}/tooltip`);
    check('the hover card shows the name and head', [(await text(page)).includes('Notch'), (await heads('body')).length], [true, 1]);

    await page.goto(`${pub}members/${other}/`);
    check('an unlinked member shows no head', (await heads('.memberHeader')).length, 0);

    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='' WHERE user_id=${player}`);
    await page.goto(threadUrl);
    check('a blank name shows "Minecraft account"', (await page.textContent('.message-userDetails')).includes(phrase('mcn_craftlink_minecraft_account')), true);
    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='Notch' WHERE user_id=${player}`);

    await withOptions({ mcnCraftlinkHeadSource: 'crafatar' }, async () => {
      await page.goto(threadUrl);
      check('Crafatar can be chosen', await heads('.message-userDetails'), [`https://crafatar.com/avatars/${NOTCH_HEX}?size=40&overlay`]);
    });
    await withOptions({ mcnCraftlinkHeadSource: 'custom', mcnCraftlinkHeadCustom: 'https://heads.example/{uuid_dashed}/{size}.png' }, async () => {
      await page.goto(threadUrl);
      check('a custom pattern fills in the UUID and size', await heads('.message-userDetails'), [`https://heads.example/${NOTCH}/40.png`]);
    });
    await withOptions({ mcnCraftlinkHeadSource: 'custom', mcnCraftlinkHeadCustom: '' }, async () => {
      await page.goto(threadUrl);
      check('an empty custom pattern falls back to mc-heads.net', await heads('.message-userDetails'), [`https://mc-heads.net/avatar/${NOTCH_HEX}/40`]);
    });

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dev('deleteThread', threadId);
    sql('DELETE FROM xf_mcn_craftlink_link');
  }
});
