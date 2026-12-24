// The Minecraft name and head beside posts, on profiles and in hover cards, and the image source option.
const { D, sql, check, launch, pub, userId, phrase, errorLogCount, text, openPage, login, shots, NOTCH, reset, dev, withOptions, linkPlayer, addPunishment, JEB } = require('./lib');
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

test('The Deported notice', async () => {
  reset();
  const errorsBefore = errorLogCount();
  dev('makeModerator', 'cl_mod', 'viewPunishments,viewPunishmentStaff,viewDeportedNotice');
  const player = userId('cl_player');
  linkPlayer(player, NOTCH, 'Notch');
  linkPlayer(userId('cl_other'), JEB, 'jeb_');
  const threadId = dev('makeThread', 'cl_player', 'CraftLink deported test');
  dev('reply', threadId, 'cl_other');
  const threadUrl = `${pub}threads/${threadId}/`;
  addPunishment(1, { punishment_type: 'deportation', reason: 'Secret reason', start_date: 1700000000, end_date: 1700086400 });
  // 15 June 2100, noon UTC
  addPunishment(2, { punishment_type: 'deportation', reason: 'Secret reason', end_date: 4116744000 });
  addPunishment(3, { minecraft_uuid: JEB, minecraft_name: 'jeb_' });
  const browser = await launch();
  try {
    const mod = await openPage(browser), guest = await openPage(browser), other = await openPage(browser), own = await openPage(browser);
    await login(mod, 'cl_mod');
    await login(other, 'cl_other');
    await login(own, 'cl_player');
    const notice = page => page.locator('.mcnCraftlinkDeported');

    for (const [who, page] of [['a moderator', mod], ['a guest', guest], ['another member', other], ['the deported member', own]]) {
      await page.goto(threadUrl);
      check(`${who} sees one notice, under the deported member's name`, await page.locator('.message').filter({ hasText: 'Notch' }).locator('.mcnCraftlinkDeported').count(), 1);
      check(`${who} sees no other notice`, await notice(page).count(), 1);
      check(`${who} sees when it ends`, (await notice(page).textContent()).trim(), 'Deported until Jun 15, 2100');
      check(`${who} isn't told the reason`, (await page.content()).includes('Secret reason'), false);
      check(`${who} gets a link only with the portal's permission`, await notice(page).locator('a').count(), page === mod ? 1 : 0);
    }
    check("the link opens the player's page", new URL(await notice(mod).locator('a').getAttribute('href'), pub).href, `${pub}punishments/player/${NOTCH}/`);
    await shots(mod, 'deported_thread', threadUrl, 'cl_mod');

    await mod.goto(`${pub}members/${player}/`);
    check('it shows on the profile', await notice(mod).count(), 1);
    await mod.waitForLoadState('networkidle');
    await mod.screenshot({ path: `${D}/shots/deported_profile.png` });
    await mod.goto(`${pub}members/${player}/tooltip`);
    check('it shows in the hover card', await notice(mod).count(), 1);

    sql('UPDATE xf_mcn_craftlink_punishment SET end_date=0 WHERE source_id=2');
    await guest.goto(threadUrl);
    check('without an end it only says Deported', (await notice(guest).textContent()).trim(), phrase('mcn_craftlink_deported'));
    sql('UPDATE xf_mcn_craftlink_punishment SET is_lifted=1 WHERE source_id=2');
    await guest.goto(threadUrl);
    check('it goes away when lifted', await notice(guest).count(), 0);

    check('no JavaScript errors', [mod, guest, other, own].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dev('deleteThread', threadId);
    sql('DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment');
  }
});
