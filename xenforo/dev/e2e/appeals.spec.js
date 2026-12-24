// Appealing a punishment, from the player's side and the staff's.
const { D, sql, check, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, JEB, reset, dev, withOptions, linkPlayer, addPunishment, text, submitForm } = require('./lib');
const { test } = require('@playwright/test');

const now = Math.floor(Date.now() / 1000);
const mine = `${pub}appeals/`;
const row = (page, type) => page.locator('.mcnCraftlinkPunishment', { has: page.locator(`.mcnCraftlinkPunishment-icon--${type}`) }).first();
const actions = async (page, type) => (await row(page, type).locator('.mcnCraftlinkPunishment-actions').allTextContents()).join(' ').replace(/\s+/g, ' ').trim();
const overlay = page => page.locator('.overlay-container.is-active .overlay');
const messages = page => page.locator('.mcnCraftlinkAppealMessage');
const appealOf = sourceId => sql(`SELECT appeal_id FROM xf_mcn_craftlink_appeal WHERE source_id=${sourceId} ORDER BY appeal_id DESC LIMIT 1`);
const rested = () => sql("DELETE FROM xf_flood_check WHERE flood_action='mcn_craftlink_appeal'");
// Sends the open box, and waits for the page it leads to.
const send = async page => {
  await Promise.all([page.waitForNavigation(), overlay(page).locator('button[type=submit]').click()]);
  await page.waitForLoadState('networkidle');
};
const appeal = async (page, type, message) => {
  rested();
  await row(page, type).getByRole('link', { name: 'Appeal', exact: true }).click();
  await overlay(page).locator('textarea[name=message]').fill(message);
  await send(page);
};
const reply = async (page, message) => {
  rested();
  await page.fill('.mcnCraftlinkAppealReply textarea', message);
  await submitForm(page, '.mcnCraftlinkAppealReply');
};
const seed = () => {
  reset();
  rested();
  sql("DELETE FROM xf_user_alert WHERE content_type='mcn_craftlink_appeal'");
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  linkPlayer(userId('cl_other'), JEB, 'jeb_');
  addPunishment(1, { reason: 'Griefing', start_date: now - 100, end_date: now + 86400 * 30 });
  addPunishment(2, { punishment_type: 'mute', reason: 'Spam', start_date: now - 200 });
  addPunishment(3, { punishment_type: 'warn', is_lifted: 1, start_date: now - 500 });
  addPunishment(4, { punishment_type: 'mute', minecraft_uuid: JEB, minecraft_name: 'jeb_' });
};

test('A player appeals', async () => {
  seed();
  dev('makeModerator', 'cl_mod', 'handleAppeals');
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const player = await openPage(browser), other = await openPage(browser), mod = await openPage(browser), guest = await openPage(browser);
    await login(player, 'cl_player');
    await login(other, 'cl_other');
    await login(mod, 'cl_mod');

    await player.goto(mine);
    check('with appeals off there is no button', await actions(player, 'ban'), '');

    await withOptions({ mcnCraftlinkAppeals: 1 }, async () => {
      await guest.goto(mine);
      check('a guest is asked to log in', await guest.locator('.p-body a[href*="login"]').count() > 0, true);

      await player.goto(mine);
      check('only active punishments are listed', await player.locator('.mcnCraftlinkPunishment').count(), 2);
      check('each can be appealed', [await actions(player, 'ban'), await actions(player, 'mute')], ['Appeal', 'Appeal']);

      const typed = 'I <b>did not</b> do it\n[b]Really[/b] & see https://example.com/proof';
      await appeal(player, 'ban', typed);
      check('the appeal opens', player.url(), `${mine}${appealOf(1)}/`);
      check('the text shows as typed', (await messages(player).locator('.mcnCraftlinkAppealMessage-text').innerText()).trim(), typed);
      check('its link works', await messages(player).locator('a[href="https://example.com/proof"]').count(), 1);

      await reply(player, 'One more thing');
      check('the reply is added', await messages(player).count(), 2);
      await player.fill('.mcnCraftlinkAppealReply textarea', 'Too soon');
      await submitForm(player, '.mcnCraftlinkAppealReply');
      check('messages wait for each other', (await text(player)).includes('You must wait'), true);

      const page = `${mine}${appealOf(1)}/`;
      check('nobody else can open it', (await other.goto(page)).status(), 404);
      check('nor a guest', (await guest.goto(page)).status(), 403);
      await mod.goto(page);
      await reply(mod, 'Which house was it?');
      await player.goto(`${pub}account/alerts`);
      check('the player is told', (await text(player)).includes('Staff answered your appeal of the Ban.'), true);
      await player.goto(page);
      check('without a name', [(await messages(player).last().textContent()).includes('Staff'), (await player.content()).includes('cl_mod')], [true, false]);
      await reply(player, 'The blue one');
      await mod.goto(`${pub}account/alerts`);
      check('staff who wrote are told', (await text(mod)).includes('cl_player answered in their appeal of a Ban.'), true);

      // From the profile's tab
      await player.goto(`${pub}members/${userId('cl_player')}/`);
      await player.click('#punishments');
      await row(player, 'mute').waitFor();
      check('the open appeal is linked', await actions(player, 'ban'), 'View appeal');
      check('a lifted one has nothing', await actions(player, 'warn'), '');
      await appeal(player, 'mute', 'From my profile');
      check('it opens from the profile too', player.url(), `${mine}${appealOf(2)}/`);

      sql(`UPDATE xf_mcn_craftlink_appeal SET state='denied', decide_date=UNIX_TIMESTAMP() WHERE source_id=2`);
      await player.reload();
      check('once decided it is read only', [await player.locator('.mcnCraftlinkAppealReply').count(), /Denied\.[\s\S]*You can appeal again from/.test(await text(player))], [0, true]);
      await player.goto(mine);
      check('the button waits', /^You can appeal again from .+\.$/.test(await actions(player, 'mute')), true);
      check('both appeals are listed', await player.locator('.mcnCraftlinkPunishment--onePlayer.fauxBlockLink').count(), 2);

      sql('UPDATE xf_mcn_craftlink_punishment SET is_lifted=1 WHERE source_id=1');
      await player.goto(page);
      check('it ends with the punishment', [(await text(player)).includes('The punishment has ended'), await player.locator('.mcnCraftlinkAppealReply').count()], [true, 0]);
      sql('UPDATE xf_mcn_craftlink_punishment SET is_lifted=0 WHERE source_id=1');

      await shots(player, 'appeals_mine', mine, 'cl_player');
      await shots(player, 'appeals_view', page, 'cl_player');
      sql("DELETE FROM xf_mcn_craftlink_appeal WHERE source_id=2");
      for (const width of [1280, 390]) {
        await player.setViewportSize({ width, height: 900 });
        await player.goto(mine);
        await row(player, 'mute').getByRole('link', { name: 'Appeal', exact: true }).click();
        await overlay(player).waitFor();
        await player.waitForTimeout(400);
        await player.screenshot({ path: `${D}/shots/appeals_create_${width}.png` });
      }
    });

    check('no JavaScript errors', [player, other, mod, guest].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql("DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; DELETE FROM xf_user_alert WHERE content_type='mcn_craftlink_appeal'");
  }
});
