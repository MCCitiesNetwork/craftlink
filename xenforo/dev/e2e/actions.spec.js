// Lifting and changing punishments from the forum, with the answers sent as a game server sends them.
const { sql, check, apiCall, keyOf, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, JEB, reset, dev, linkPlayer, addPunishment, text } = require('./lib');
const { test } = require('@playwright/test');

const now = Math.floor(Date.now() / 1000);
const portal = `${pub}punishments/`;
const ALL = 'viewPunishments,viewPunishmentStaff,liftPunishments,changePunishmentReason,changePunishmentEnd';
const row = (page, type) => page.locator('.mcnCraftlinkPunishment', { has: page.locator(`.mcnCraftlinkPunishment-icon--${type}`) }).first();
const buttons = async (page, type) => (await row(page, type).locator('.mcnCraftlinkPunishment-actions').allTextContents()).join(' ').trim().split(/\s+/).filter(Boolean);
const overlay = page => page.locator('.overlay-container.is-active .overlay');
const open = async (page, type, name) => {
  await row(page, type).getByRole('link', { name, exact: true }).click();
  await overlay(page).waitFor();
};
// Sends the open box, and waits for the page behind it to load again.
const send = async page => {
  await Promise.all([page.waitForNavigation(), overlay(page).locator('button[type=submit]').click()]);
  await page.waitForLoadState('networkidle');
};
// XenForo draws its own icon over a radio button, so its label is what gets clicked.
const choose = (page, value) => overlay(page).locator('label', { has: page.locator(`input[name=ends][value=${value}]`) }).click();
const online = actions => apiCall('POST', 'servers/status', keyOf('CraftLink test A'), { players_online: 1, players_max: 10, actions });
// Takes the waiting action as a game server does, and answers it. Returns what the server was given.
const answer = async result => {
  const key = keyOf('CraftLink test A');
  const { json } = await apiCall('POST', 'jobs/claim', key, { types: ['punishment_action', 'deportation_action'] });
  check('one action was waiting', json.jobs.length, 1);
  check('the answer is taken', (await apiCall('POST', `jobs/${json.jobs[0].id}/result`, key, { reason: null, warnings: [], punishment: null, ...result })).status, 200);
  return json.jobs[0].payload;
};
const seed = () => {
  reset();
  dev('makeModerator', 'cl_mod', ALL);
  dev('makeModerator', 'cl_mod2', 'viewPunishments,changePunishmentEnd');
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  addPunishment(1, { reason: 'Griefing', start_date: now - 100 });
  addPunishment(2, { punishment_type: 'mute', reason: 'Spam', start_date: now - 200, end_date: now + 86400 });
  addPunishment(3, { punishment_type: 'deportation', minecraft_uuid: JEB, minecraft_name: 'jeb_', reason: 'Alt account', start_date: now - 300 });
  addPunishment(4, { punishment_type: 'kick', start_date: now - 400 });
  addPunishment(5, { punishment_type: 'warn', is_lifted: 1, start_date: now - 500 });
};

test('Lifting and changing punishments from the forum', async () => {
  seed();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const mod = await openPage(browser), mod2 = await openPage(browser), member = await openPage(browser), own = await openPage(browser);
    await login(mod, 'cl_mod');
    await login(mod2, 'cl_mod2');
    await login(member, 'cl_other');
    await login(own, 'cl_player');

    check('the moderator can open the list', [(await mod.goto(portal)).status(), await mod.locator('.mcnCraftlinkPunishment').count()], [200, 5]);
    check('only active punishments have buttons', [await buttons(mod, 'ban'), await buttons(mod, 'kick'), await buttons(mod, 'warn')], [['Lift', 'Change'], [], []]);
    await mod2.goto(portal);
    check('with one permission there is one button', await buttons(mod2, 'ban'), ['Change']);
    check('a member cannot lift', (await member.goto(`${pub}punishments/${sql('SELECT punishment_id FROM xf_mcn_craftlink_punishment WHERE source_id=1')}/lift`)).status(), 403);
    await own.goto(`${pub}members/${userId('cl_player')}/punishments`);
    check('the player sees no buttons on their own', await buttons(own, 'ban'), []);

    await open(mod, 'ban', 'Lift');
    check('without a server it says so at once', (await overlay(mod).textContent()).includes('No game server can do this right now'), true);
    await online(['punishment', 'deportation']);

    await mod.goto(portal);
    await open(mod, 'ban', 'Lift');
    check('the box names the player and the punishment', /Notch[\s\S]*Ban: Griefing/.test(await overlay(mod).textContent()), true);
    await send(mod);
    check('it is pending, on the same page', [mod.url(), await buttons(mod, 'ban')], [portal, ['Pending']]);
    await answer({ code: 'done', punishment: { reason: 'Griefing', ends_at: null, lifted: true } });
    await mod.goto(portal);
    check('it is lifted by the forum account', (await row(mod, 'ban').textContent()).includes('Lifted by cl_mod'), true);
    check('whose profile is linked', await row(mod, 'ban').locator('.mcnCraftlinkPunishment-meta a[href*="members/"]').count(), 1);
    await mod2.goto(portal);
    check('staff names need their own permission', (await row(mod2, 'ban').textContent()).includes('cl_mod'), false);

    // Only the reason, then only the end, then both.
    await open(mod, 'mute', 'Change');
    await overlay(mod).locator('input[name=reason]').fill('Spam & <b>ads</b>');
    await send(mod);
    let given = await answer({ code: 'done', punishment: { reason: 'Spam & <b>ads</b>', ends_at: now + 86400, lifted: false } });
    check('only the reason was sent', [given.changes, given.expected], [{ reason: 'Spam & <b>ads</b>' }, { reason: 'Spam' }]);
    await mod.goto(portal);
    check('the new reason shows as typed', (await row(mod, 'mute').textContent()).includes('Spam & <b>ads</b>'), true);

    await mod2.goto(portal);
    await open(mod2, 'mute', 'Change');
    check('someone who may change the end sees only that', await overlay(mod2).locator('input[name=reason]').count(), 0);
    await choose(mod2, 'permanent');
    await send(mod2);
    given = await answer({ code: 'done', punishment: { reason: 'Spam & <b>ads</b>', ends_at: null, lifted: false } });
    check('only the end was sent', [given.changes, given.expected], [{ ends_at: null }, { ends_at: now + 86400 }]);

    await mod.goto(portal);
    await open(mod, 'mute', 'Change');
    await overlay(mod).locator('input[name=reason]').fill('Other');
    await choose(mod, 'date');
    await overlay(mod).locator('input[name=end_date]').fill('2090-05-06T07:08');
    await send(mod);
    given = await answer({ code: 'done', punishment: { reason: 'Other', ends_at: 3798000000, lifted: false } });
    check('both were sent', Object.keys(given.changes).sort(), ['ends_at', 'reason']);
    check('the end is the one typed', Math.abs(given.changes.ends_at - Date.UTC(2090, 4, 6, 7, 8) / 1000) <= 14 * 3600, true);

    await mod.goto(portal);
    await open(mod, 'mute', 'Change');
    await overlay(mod).locator('button[type=submit]').click();
    await mod.waitForFunction(() => document.body.textContent.includes('Nothing was changed.'));
    check('nothing is queued for no change', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_job'), '0');

    // Refused, left over, and never answered: each is told to who asked.
    await mod.goto(portal);
    await open(mod, 'deportation', 'Lift');
    await send(mod);
    await answer({ code: 'refused', reason: 'mute_unknown' });
    await mod.goto(portal);
    check('after a refusal the buttons are back', await buttons(mod, 'deportation'), ['Lift', 'Change']);
    await open(mod, 'deportation', 'Lift');
    await send(mod);
    sql('UPDATE xf_mcn_craftlink_action SET expiry_date = UNIX_TIMESTAMP() - 1 WHERE state = "pending"');
    await mod.goto(portal);
    check('after 15 minutes the buttons are back', await buttons(mod, 'deportation'), ['Lift', 'Change']);
    await open(mod, 'deportation', 'Lift');
    await send(mod);
    await answer({ code: 'done', warnings: ['group_not_removed'], punishment: { reason: 'Alt account', ends_at: null, lifted: true } });
    await mod.goto(`${pub}account/alerts`);
    const alerts = await text(mod);
    check('the refusal is told', alerts.includes("Your action on jeb_'s Deportation was refused. Deportation doesn't know which mute belongs to it."), true);
    check('the silence is told', alerts.includes("No game server confirmed your action on jeb_'s Deportation."), true);
    check('what was left over is told', alerts.includes('The player may still be in the deported group.'), true);
    check('nothing else is told', sql("SELECT GROUP_CONCAT(a.action, ' ', x.action_id - (SELECT MIN(action_id) FROM xf_mcn_craftlink_action) ORDER BY a.alert_id) FROM xf_user_alert a LEFT JOIN xf_mcn_craftlink_action x ON x.action_id = a.content_id WHERE a.content_type='mcn_craftlink_action'"), 'refused 4,unconfirmed 5,warning 6');

    await mod.goto(`${pub}punishments/log`);
    const log = await mod.locator('.mcnCraftlinkPunishment').allTextContents();
    check('the log has every action, newest first', [log.length, /Lift deportation[\s\S]*Done/.test(log[0]), /Not confirmed/.test(log[1]), /Refused/.test(log[2])], [7, true, true, true]);
    const tabsAt = async url => { await mod.goto(url); return (await mod.locator('.block-tabHeader').boundingBox()).y; };
    check('the tabs stay in place', await tabsAt(`${pub}punishments/log`), await tabsAt(portal));
    await mod.goto(`${pub}punishments/log`);
    check('a refusal stands out', await mod.locator('.label--red').allTextContents(), ['Not confirmed', 'Refused']);
    check('it shows old and new values', /Change mute[\s\S]*Spam[\s\S]*Other[\s\S]*Ends:[\s\S]*Permanent[\s\S]*2090/.test(log[3]), true);
    sql('DELETE FROM xf_mcn_craftlink_punishment WHERE source_id = 3');
    check('it outlives the punishment', [(await mod.goto(`${pub}punishments/log`)).status(), await mod.locator('.mcnCraftlinkPunishment').count()], [200, 7]);
    check('the log needs the staff permission', [(await mod2.goto(`${pub}punishments/log`)).status(), await mod2.goto(portal) && await mod2.locator('.tabs-tab', { hasText: 'Log' }).count()], [403, 0]);

    // From the profile's tab, and back to it.
    const profile = `${pub}members/${userId('cl_player')}/`;
    await mod.goto(profile);
    await mod.click('#punishments');
    await row(mod, 'mute').waitFor();
    await open(mod, 'mute', 'Lift');
    await overlay(mod).locator('button[type=submit]').click();
    await mod.locator('.mcnCraftlinkPunishment-actions', { hasText: 'Pending' }).waitFor();
    check('the tab is still open', mod.url().endsWith('#punishments'), true);
    await answer({ code: 'already_lifted', punishment: { reason: 'Other', ends_at: null, lifted: true } });
    await mod.goto(portal);
    check('nobody is credited when it was lifted already', (await row(mod, 'mute').textContent()).includes('Lifted by'), false);

    addPunishment(6, { reason: 'A long reason that staff typed out in full, with a link https://example.com/' + 'x'.repeat(120), start_date: now - 50, end_date: now + 86400 * 30 });
    await shots(mod, 'actions_portal', portal, 'cl_mod');
    await shots(mod, 'actions_player', `${pub}punishments/player/${NOTCH}/`, 'cl_mod');
    await shots(mod, 'actions_log', `${pub}punishments/log`, 'cl_mod');
    for (const width of [1280, 390]) {
      await mod.setViewportSize({ width, height: 900 });
      await mod.goto(portal);
      await open(mod, 'ban', 'Change');
      await mod.waitForTimeout(400);
      await mod.screenshot({ path: `${require('./lib').D}/shots/actions_change_${width}.png` });
    }

    check('no JavaScript errors', [mod, mod2, member, own].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql("DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_action; DELETE FROM xf_mcn_craftlink_job; DELETE FROM xf_user_alert WHERE content_type='mcn_craftlink_action'");
  }
});
