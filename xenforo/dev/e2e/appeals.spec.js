// Appealing a punishment, from the player's side and the staff's.
const { D, sql, check, apiCall, keyOf, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, JEB, reset, dev, withOptions, linkPlayer, addPunishment, text, submitForm } = require('./lib');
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
    sql("DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; DELETE FROM xf_mcn_craftlink_appeal_vote; DELETE FROM xf_user_alert WHERE content_type='mcn_craftlink_appeal'");
  }
});

test('The ways to an appeal', async () => {
  seed();
  // Staff who are punished themselves: they see the portal, and their own row in it.
  // It is the newest, so it is the first warning on the page.
  dev('makeModerator', 'cl_mod', 'handleAppeals,viewPunishments,viewPunishmentStaff,liftPunishments,changePunishmentReason,changePunishmentEnd');
  linkPlayer(userId('cl_mod'), '33333333-3333-4333-8333-333333333333', 'Punished_Mod');
  addPunishment(5, { punishment_type: 'warn', minecraft_uuid: '33333333-3333-4333-8333-333333333333', minecraft_name: 'Punished_Mod', reason: 'Swearing', start_date: now });
  const errorsBefore = errorLogCount();
  const browser = await launch();
  const portal = `${pub}punishments/`;
  const menu = async page => { await page.goto(`${pub}account/visitor-menu`); return page.locator('a.menu-linkRow[href$="appeals/"]').count(); };
  const side = async page => { await page.goto(`${pub}account/minecraft/`); return page.locator('.p-body a.blockLink[href$="appeals/"]').count(); };
  const dates = async page => (await page.locator('.mcnCraftlinkPunishment-meta li:first-child').allTextContents()).map(d => d.trim().split(' ')[0]);
  try {
    const mod = await openPage(browser), player = await openPage(browser), other = await openPage(browser);
    await login(mod, 'cl_mod');
    await login(player, 'cl_player');
    await login(other, 'cl_mod2');

    await mod.goto(portal);
    check('with appeals off your own row has no button', await actions(mod, 'warn'), '');
    check('nor is there a link in the menu', await menu(mod), 0);

    await withOptions({ mcnCraftlinkAppeals: 1 }, async () => {
      await mod.goto(portal);
      check('your own punishment can be appealed from the portal', await actions(mod, 'warn'), 'Appeal');
      check("others' can't", (await actions(mod, 'ban')).includes('Appeal'), false);
      await shots(mod, 'appeals_portal', portal, 'cl_mod');
      await mod.goto(`${portal}player/33333333-3333-4333-8333-333333333333/`);
      check('and from your player page', await actions(mod, 'warn'), 'Appeal');
      await mod.goto(portal);
      await appeal(mod, 'warn', 'From the portal');
      check('it opens', mod.url(), `${mine}${appealOf(5)}/`);
      await mod.goto(portal);
      check('then the portal leads to it', await actions(mod, 'warn'), 'View appeal');

      check('a punished member has the link in both menus', [await menu(player), await side(player)], [1, 1]);
      check('a member without punishments has neither', [await menu(other), await side(other)], [0, 0]);

      await player.goto(mine);
      await appeal(player, 'ban', 'Please');
      await mod.goto(`${mine}${appealOf(1)}/`);
      check('staff see when it was given', await dates(mod), ['Punished:']);
      await mod.goto(`${pub}appeals/manage`);
      check('and the list says when it was appealed', await dates(mod), ['Appealed:', 'Appealed:']);
      await shots(mod, 'appeals_dates_list', `${pub}appeals/manage`, 'cl_mod');
      await shots(mod, 'appeals_dates_view', `${mine}${appealOf(1)}/`, 'cl_mod');
    });
    check('with appeals off again the link stays for an earlier appeal', await menu(player), 1);

    check('no JavaScript errors', [mod, player, other].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql("DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; DELETE FROM xf_user_alert WHERE content_type='mcn_craftlink_appeal'");
  }
});

test('Staff decide appeals', async () => {
  seed();
  dev('makeModerator', 'cl_mod', 'handleAppeals,viewPunishments,viewPunishmentStaff,liftPunishments,changePunishmentReason,changePunishmentEnd');
  dev('makeModerator', 'cl_mod2', 'handleAppeals');
  const errorsBefore = errorLogCount();
  const browser = await launch();
  const manage = `${pub}appeals/manage`;
  const key = keyOf('CraftLink test A');
  const answer = async result => {
    const { json } = await apiCall('POST', 'jobs/claim', key, { types: ['punishment_action', 'deportation_action'] });
    check('one action was waiting', json.jobs.length, 1);
    check('the answer is taken', (await apiCall('POST', `jobs/${json.jobs[0].id}/result`, key, { reason: null, warnings: [], punishment: null, ...result })).status, 200);
    return json.jobs[0].payload;
  };
  const open = async (page, name) => {
    await page.locator('.mcnCraftlinkPunishment-actions').first().getByRole('link', { name, exact: true }).click();
    await overlay(page).waitFor();
  };
  const vote = async (page, side) => {
    await page.waitForLoadState('networkidle');
    await Promise.all([page.waitForNavigation(), page.locator('.mcnCraftlinkVotes button', { hasText: side }).click()]);
    await page.waitForLoadState('networkidle');
  };
  const votes = page => page.locator('.mcnCraftlinkVotes-side').evaluateAll(sides => sides.map(side =>
    [side.firstElementChild, ...side.querySelectorAll('li')].map(e => e.textContent.replace(/\s+/g, ' ').trim()).join(' ')));
  const badge = page => page.locator('.p-staffBar-link[href*="appeals/manage"]').evaluateAll(links => links.map(l => l.dataset.badge));
  try {
    const player = await openPage(browser), mod = await openPage(browser), mod2 = await openPage(browser);
    await login(player, 'cl_player');
    await login(mod, 'cl_mod');
    await login(mod2, 'cl_mod2');
    await withOptions({ mcnCraftlinkAppeals: 1, mcnCraftlinkAppealCooldown: 0 }, async () => {
      await apiCall('POST', 'servers/status', key, { players_online: 1, players_max: 10, actions: ['punishment', 'deportation'] });
      await player.goto(mine);
      check('a player has no count', await badge(player), []);
      await appeal(player, 'mute', 'Please unmute me');
      await player.goto(mine);
      await appeal(player, 'ban', 'Please unban me');
      const ban = `${mine}${appealOf(1)}/`, mute = `${mine}${appealOf(2)}/`;

      await mod2.goto(pub);
      check('the staff bar counts both', await badge(mod2), ['2']);
      await mod2.click('.p-staffBar-link[href*="appeals/manage"]');
      await mod2.waitForLoadState('networkidle');
      check('without the portal there is one tab', (await mod2.locator('.block-tabHeader .tabs-tab').allTextContents()).map(s => s.trim()), ['Appeals']);
      await mod2.goto(ban);
      check('without lifting or changing there is only Deny', await actions(mod2, 'ban'), 'Deny');
      await reply(mod2, 'Which house was it?');
      check('answered ones are not counted', await badge(mod2), ['1']);

      // Votes guide staff, and the player never sees them.
      await vote(mod2, 'Against');
      check('without the permission for staff names there are only counts', await votes(mod2), ['For 0', 'Against 1']);
      await mod.goto(ban);
      await vote(mod, 'Against');
      check('those who may see staff names see who voted', await votes(mod), ['For 0', 'Against 2 cl_mod2 cl_mod']);
      await vote(mod, 'For');
      check('a vote can be changed', await votes(mod), ['For 1 cl_mod', 'Against 1 cl_mod2']);
      check('the own one is marked', (await mod.locator('.mcnCraftlinkVotes button[aria-pressed=true]').textContent()).trim().startsWith('For'), true);
      await vote(mod, 'For');
      check('choosing it again takes it back', await votes(mod), ['For 0', 'Against 1 cl_mod2']);
      await vote(mod, 'For');
      await shots(mod, 'appeals_votes', ban, 'cl_mod');
      await player.goto(ban);
      check('the player sees no votes', [await player.locator('.mcnCraftlinkVotes').count(), /Staff votes|Against/.test(await text(player))], [0, false]);

      await mod.goto(manage);
      check('the list shows the count', (await mod.locator('.mcnCraftlinkPunishment', { hasText: 'Ban' }).textContent()).includes('1 for, 1 against'), true);
      const [from, to] = ['cl_player', 'cl_mod'].map(userId), swap = (a, b) => sql(`UPDATE xf_mcn_craftlink_appeal SET user_id=${b} WHERE punishment_type='ban' AND user_id=${a}`);
      swap(from, to);
      await mod.goto(manage);
      check('but not on an appeal of their own', (await mod.locator('.mcnCraftlinkPunishment', { hasText: 'Ban' }).textContent()).includes('1 for'), false);
      swap(to, from);
      await mod.goto(manage);
      check('those waiting come first', (await mod.locator('.mcnCraftlinkPunishment').allTextContents()).map(s => /Mute|Ban/.exec(s)[0]), ['Mute', 'Ban']);
      const tabsAt = async url => { await mod.goto(url); return (await mod.locator('.block-tabHeader').boundingBox()).y; };
      check('the tabs stay in place', await tabsAt(manage), await tabsAt(`${pub}punishments/`));
      await shots(mod, 'appeals_manage', manage, 'cl_mod');

      // Accept by shortening
      await mod.goto(ban);
      check('those who may lift and change get only Accept and Deny too', await actions(mod, 'ban'), 'Accept Deny');
      await open(mod, 'Accept');
      const fields = overlay(mod).locator('.js-craftlinkAcceptChange');
      check('lifting needs no fields', await fields.isVisible(), false);
      await overlay(mod).locator('label', { has: mod.locator('input[name=accept_by][value=change]') }).click();
      await fields.locator('input[name=reason]').waitFor({ state: 'visible' });
      await fields.locator('input[name=reason]').fill('Griefing, first time');
      const sooner = now + 86400 * 7;
      await fields.locator('input[name=end_date]').fill(new Date(sooner * 1000).toISOString().slice(0, 16));
      await overlay(mod).locator('textarea[name=message]').fill('We made it shorter.');
      for (const width of [1280, 390]) {
        await mod.setViewportSize({ width, height: 900 });
        await mod.waitForTimeout(400);
        await mod.screenshot({ path: `${D}/shots/appeals_accept_${width}.png` });
      }
      await mod.setViewportSize({ width: 1280, height: 900 });
      await send(mod);
      check('it waits for the server', await actions(mod, 'ban'), 'Pending');
      await player.goto(ban);
      check('the player still sees it open', (await player.locator('.p-title .label').textContent()).trim(), 'Open');
      const given = await answer({ code: 'done', punishment: { reason: 'Griefing, first time', ends_at: sooner, lifted: false } });
      check('the new reason and the earlier end were sent', [given.changes.reason, Math.abs(given.changes.ends_at - sooner) <= 14 * 3600], ['Griefing, first time', true]);
      check('the ban now ends sooner', Number(sql('SELECT end_date FROM xf_mcn_craftlink_punishment WHERE source_id=1')), sooner);
      await player.goto(ban);
      check('the player sees what changed', /Accepted\. The punishment was changed\.[\s\S]*Reason: Griefing, first time/.test(await text(player)), true);
      check('and that it is still active', (await row(player, 'ban').textContent()).includes('Active'), true);
      check('nor are there votes', await player.locator('.mcnCraftlinkVotes').count(), 0);
      check('who decided is not said', (await player.content()).includes('cl_mod'), false);

      await mod.goto(ban);
      check('the votes stay, without buttons', [await votes(mod), await mod.locator('.mcnCraftlinkVotes button').count()], [['For 1 cl_mod', 'Against 1 cl_mod2'], 0]);

      // Accept by lifting
      await mod.goto(mute);
      await open(mod, 'Accept');
      await send(mod);
      await answer({ code: 'done', punishment: { reason: 'Spam', ends_at: null, lifted: true } });
      await player.goto(`${pub}account/alerts`);
      const alerts = await text(player);
      check('the player is told of both', [alerts.includes('the Mute was lifted'), alerts.includes('the Ban was changed')], [true, true]);

      // Appeal again, deny, reopen
      await player.goto(mine);
      await appeal(player, 'ban', 'It is still too long');
      const second = `${mine}${appealOf(1)}/`;
      await mod.goto(second);
      check('earlier appeals are linked', await mod.locator(`.fauxBlockLink-blockLink[href*="appeals/${ban.match(/(\d+)\/$/)[1]}/"]`).count(), 1);
      await shots(mod, 'appeals_staff_view', second, 'cl_mod');
      await mod.goto(second);
      await open(mod, 'Deny');
      await overlay(mod).locator('textarea[name=message]').fill('No.');
      await send(mod);
      check('it is denied', [(await mod.locator('.p-title .label').textContent()).trim(), await actions(mod, 'ban')], ['Denied', 'Reopen']);
      check('the player does not see earlier ones there', (await player.goto(second)) && (await text(player)).includes('Earlier appeals'), false);
      await open(mod, 'Reopen');
      await send(mod);
      check('it is open again', (await mod.locator('.p-title .label').textContent()).trim(), 'Open');
      // The two can be decided in the same second. The last one comes first.
      sql("UPDATE xf_mcn_craftlink_appeal SET decide_date=decide_date-60 WHERE outcome='changed'");
      await mod.goto(`${manage}&state=accepted`);
      check('accepted ones say how', (await mod.locator('.mcnCraftlinkPunishment-state').allTextContents()).map(s => s.trim()), ['Lifted', 'Changed']);
      await mod.goto(`${manage}&state=denied`);
      check('none is denied now', await mod.locator('.mcnCraftlinkPunishment').count(), 0);
    });
    check('no JavaScript errors', [player, mod, mod2].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql("DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_action; DELETE FROM xf_mcn_craftlink_job; DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; DELETE FROM xf_mcn_craftlink_appeal_vote; DELETE FROM xf_user_alert WHERE content_type LIKE 'mcn_craftlink_%'");
  }
});
