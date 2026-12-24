// The punishments portal and the player pages: who may open them, what a row shows, search and filters.
const { D, sql, check, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, JEB, reset, dev, linkPlayer, addPunishment } = require('./lib');
const { test } = require('@playwright/test');

const NAMELESS = '11111111-1111-4111-8111-111111111111', FILLER = '22222222-2222-4222-8222-222222222222';
const now = Math.floor(Date.now() / 1000);
const portal = `${pub}punishments/`;
const playerUrl = uuid => `${pub}punishments/player/${uuid}/`;

const seed = () => {
  reset();
  dev('makeModerator', 'cl_mod', 'viewPunishments,viewPunishmentStaff,viewDeportedNotice');
  dev('makeModerator', 'cl_mod2', 'viewPunishments');
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  addPunishment(1, { reason: '<b>x</b> [b]y[/b]', start_date: now - 100 });
  addPunishment(2, { punishment_type: 'mute', is_lifted: 1, lifted_by_uuid: JEB, lifted_by_name: 'jeb_', start_date: now - 200 });
  addPunishment(3, { punishment_type: 'warn', minecraft_uuid: JEB, minecraft_name: 'jeb_', staff_uuid: '', staff_name: 'Console', start_date: now - 7200, end_date: now - 3600 });
  addPunishment(4, { punishment_type: 'kick', minecraft_uuid: JEB, minecraft_name: 'jeb_', staff_uuid: '', staff_name: 'Console', start_date: now - 7300 });
  addPunishment(5, { punishment_type: 'deportation', minecraft_uuid: NAMELESS, minecraft_name: '', reason: 'Alt account', start_date: now - 7400 });
  for (let id = 6; id <= 32; id++) addPunishment(id, { minecraft_uuid: FILLER, minecraft_name: 'Filler', start_date: now - 86400 * id });
};
const rows = page => page.locator('.mcnCraftlinkPunishment');
// Each row as 'player: type', which is enough to tell the seeded ones apart.
const listed = page => page.$$eval('.mcnCraftlinkPunishment', all => all.map(r => `${r.querySelector('.mcnCraftlinkPunishment-player').textContent.trim()}: ${r.querySelector('.mcnCraftlinkPunishment-what strong').textContent.trim()}`));
const navEntry = page => page.locator('.p-nav [data-nav-id="mcnCraftlinkPunishments"]').count();

test('The punishments portal and the player pages', async () => {
  seed();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const guest = await openPage(browser), member = await openPage(browser), mod = await openPage(browser), mod2 = await openPage(browser);
    await login(member, 'cl_other');
    await login(mod, 'cl_mod');
    await login(mod2, 'cl_mod2');

    for (const [who, page] of [['a guest', guest], ['a member', member]]) {
      check(`${who} can't open the portal`, (await page.goto(portal)).status(), 403);
      check(`${who} can't open a player page`, (await page.goto(playerUrl(NOTCH))).status(), 403);
      check(`${who} sees no navigation entry`, await navEntry(page), 0);
    }

    check('a moderator can open the portal', (await mod.goto(portal)).status(), 200);
    check('a moderator sees the navigation entry', await navEntry(mod) > 0, true);
    const selected = () => mod.locator('.p-nav .p-navEl.is-selected [data-nav-id="mcnCraftlinkPunishments"]').count();
    check('Punishments is selected on the portal', await selected(), 1);
    check('the newest come first', (await listed(mod)).slice(0, 5), ['Notch: Ban', 'Notch: Mute', 'jeb_: Warning', 'jeb_: Kick', 'Unknown player: Deportation']);
    check('every row has a head and an icon', await mod.$$eval('.mcnCraftlinkPunishment', all => all.every(r => r.querySelector('.mcnCraftlinkPunishment-player img') && r.querySelector('.mcnCraftlinkPunishment-icon svg').getBoundingClientRect().width > 0)), true);
    check('25 rows on page 1', await rows(mod).count(), 25);
    check('a reason is shown as typed', (await mod.textContent('.mcnCraftlinkPunishment-what')).includes('<b>x</b> [b]y[/b]'), true);
    check('a reason never becomes HTML', await mod.locator('.mcnCraftlinkPunishment b').count(), 0);
    check('who lifted it is shown', (await rows(mod).nth(1).textContent()).includes('Lifted by jeb_'), true);
    check('a player without a name links to their page', new URL(await rows(mod).nth(4).locator('a').getAttribute('href'), pub).href, playerUrl(NAMELESS));
    // XenForo's block rows hold clearfix elements, which would shift a grid's cells.
    const edges = await mod.$$eval('.mcnCraftlinkPunishment', all => all.map(r => ['player', 'what', 'meta'].map(c => Math.round(r.querySelector(`.mcnCraftlinkPunishment-${c}`).getBoundingClientRect().left - r.getBoundingClientRect().left))));
    check('every row lines up', [new Set(edges.map(String)).size, edges[0][0] < edges[0][1], edges[0][1] === edges[0][2]], [1, true, true]);
    check('the portal is not indexed', await mod.locator('meta[name=robots][content=noindex]').count(), 1);
    await mod.goto(`${portal}&page=2`);
    check('7 rows on page 2', await rows(mod).count(), 7);

    const search = async query => { await mod.goto(`${portal}&${query}`); return listed(mod); };
    check('a search matches the start of a name', await search('name=not'), ['Notch: Ban', 'Notch: Mute']);
    check('typed wildcards find nothing', await search('name=%25'), []);
    check('an empty list says so', (await mod.textContent('.p-body')).includes('No punishments found.'), true);
    check('the type filter', await search('type=mute'), ['Notch: Mute']);
    check('the lifted filter', await search('state=lifted'), ['Notch: Mute']);
    check('the expired filter', await search('state=expired'), ['jeb_: Warning']);
    check('the active filter leaves out kicks', [(await search('state=active')).slice(0, 3), await rows(mod).count()], [['Notch: Ban', 'Unknown player: Deportation', 'Filler: Ban'], 25]);
    check('unknown filters are ignored', (await search('type=fine&state=x')).length, 25);
    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='Renamed' WHERE minecraft_uuid='${NOTCH}'`);
    check("a search finds the player's current name too", await search('name=ren'), ['Notch: Ban', 'Notch: Mute']);

    await mod.goto(portal);
    const open = async name => Promise.all([mod.waitForNavigation(), mod.locator('.block-tabHeader, .mcnCraftlinkFilters-states').getByRole('link', { name, exact: true }).last().click()]);
    const chosen = () => mod.$$eval('.block-tabHeader .is-active, .mcnCraftlinkFilters-states .is-active', all => all.map(a => a.textContent.trim()));
    check('there is a tab for each type', (await mod.locator('.block-tabHeader .tabs-tab').allTextContents()).map(t => t.trim()), ['All', 'Bans', 'Mutes', 'Warnings', 'Kicks', 'Deportations', 'Log']);
    check('All is chosen first', await chosen(), ['All', 'All']);
    const tabsAt = async () => (await mod.locator('.block-tabHeader').boundingBox()).y;
    const before = await tabsAt();
    await open('Mutes');
    check('the tabs stay in place', await tabsAt(), before);
    check('a tab shows only its type', [await listed(mod), await chosen()], [['Notch: Mute'], ['Mutes', 'All']]);
    await open('Lifted');
    check('a state keeps the tab', [await listed(mod), await chosen()], [['Notch: Mute'], ['Mutes', 'Lifted']]);
    await open('Bans');
    check('a tab keeps the state', [await listed(mod), await chosen()], [[], ['Bans', 'Lifted']]);
    await open('Kicks');
    check('kicks have no states', [await listed(mod), await chosen()], [['jeb_: Kick'], ['Kicks']]);
    await open('Bans');
    await open('Active');
    await mod.fill('.mcnCraftlinkFilters input[name=name]', 'fill');
    await Promise.all([mod.waitForNavigation(), mod.click('.mcnCraftlinkFilters button')]);
    check('a search keeps the tab and state', [await rows(mod).count(), new Set(await listed(mod)), await chosen()], [25, new Set(['Filler: Ban']), ['Bans', 'Active']]);
    await Promise.all([mod.waitForNavigation(), mod.click('.pageNav-jump--next >> visible=true')]);
    check('page 2 keeps them all', [await listed(mod), await chosen(), await mod.inputValue('.mcnCraftlinkFilters input[name=name]')], [['Filler: Ban', 'Filler: Ban'], ['Bans', 'Active'], 'fill']);
    await open('Mutes');
    check('a tab keeps the search', [await listed(mod), await mod.inputValue('.mcnCraftlinkFilters input[name=name]')], [[], 'fill']);

    check('a player page opens', (await mod.goto(playerUrl(NOTCH))).status(), 200);
    check('it lists only that player', await rows(mod).count(), 2);
    check('it links to the forum profile', await mod.locator(`.p-body-inner a[href*="members/cl_player.${userId('cl_player')}/"]`).count() > 0, true);
    check('Punishments is selected on a player page', await selected(), 1);
    check('a player page has a breadcrumb to the portal', await mod.locator('.p-breadcrumbs a[href$="punishments/"]').count() > 0, true);
    check('a player page is not indexed', await mod.locator('meta[name=robots][content=noindex]').count(), 1);
    await mod.goto(playerUrl(JEB));
    check('an unlinked player has no profile link', await mod.locator('.p-body-inner a[href*="members/"]').count(), 0);
    addPunishment(40, { minecraft_uuid: NAMELESS, minecraft_name: 'Steve', start_date: now - 86400 * 400 });
    await mod.goto(playerUrl(NAMELESS));
    check('the title uses a name from an older punishment', (await mod.textContent('.p-title-value')).trim(), 'Punishments: Steve');
    check('a player without punishments is a 404', (await mod.goto(playerUrl('33333333-3333-4333-8333-333333333333'))).status(), 404);

    for (const url of [portal, playerUrl(NOTCH)]) {
      await mod2.goto(url);
      const html = await mod2.locator('.p-body-main').innerHTML();
      // jeb_ is also a punished player on the portal, so look for who gave and lifted.
      check('staff names need their own permission', [html.includes('By '), html.includes('Lifted by')], [false, false]);
    }

    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='Notch' WHERE minecraft_uuid='${NOTCH}'`);
    addPunishment(33, { reason: 'A long reason that staff typed out in full, with a link https://example.com/' + 'x'.repeat(120), start_date: now - 50, end_date: now + 86400 * 30 });
    await shots(mod, 'punishments_portal', portal, 'cl_mod');
    await shots(mod, 'punishments_player', playerUrl(NOTCH), 'cl_mod');

    check('no JavaScript errors', [guest, member, mod, mod2].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql('DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment');
  }
});

test("The Punishments tab on a member's profile", async () => {
  seed();
  const errorsBefore = errorLogCount();
  const player = userId('cl_player');
  const tabUrl = `${pub}members/${player}/punishments`;
  const browser = await launch();
  try {
    const own = await openPage(browser), other = await openPage(browser), mod = await openPage(browser), guest = await openPage(browser);
    await login(own, 'cl_player');
    await login(other, 'cl_other');
    await login(mod, 'cl_mod');
    const tab = page => page.locator('a.tabs-tab#punishments');

    await own.goto(`${pub}members/${player}/`);
    check('members see their own tab', await tab(own).count(), 1);
    const address = own.url();
    // XenForo loads its tab script after the page. A click before that opens the tab's own address instead.
    await own.waitForFunction(() => window.XF && XF.Element.getHandler(document.querySelector('.block-tabHeader--memberTabs'), 'tabs'));
    await tab(own).click();
    await own.waitForSelector('.mcnCraftlinkPunishment');
    check('it opens without leaving the profile', [own.url().split('#')[0], await rows(own).count()], [address, 2]);
    check('without staff names', (await own.locator('.p-body-main').innerHTML()).includes('jeb_'), false);
    check('without links to the portal, which they may not open', await own.locator('.mcnCraftlinkPunishment a').count(), 0);
    await own.screenshot({ path: `${D}/shots/punishments_tab_own.png` });

    for (const [who, page] of [['another member', other], ['a guest', guest]]) {
      await page.goto(`${pub}members/${player}/`);
      check(`${who} sees no tab`, await tab(page).count(), 0);
      check(`${who} can't open its address`, (await page.goto(tabUrl)).status(), 403);
    }

    await mod.goto(`${pub}members/${player}/`);
    check('a moderator sees the tab', await tab(mod).count(), 1);
    check('its own address opens', (await mod.goto(tabUrl)).status(), 200);
    check('it is not indexed', await mod.locator('meta[name=robots][content=noindex]').count(), 1);
    check('a moderator sees staff names', (await rows(mod).first().textContent()).includes('By jeb_'), true);
    await shots(mod, 'punishments_tab', tabUrl, 'cl_mod');

    for (let id = 101; id <= 124; id++) addPunishment(id, { start_date: now - 86400 * id });
    await mod.goto(tabUrl);
    await Promise.all([mod.waitForNavigation(), mod.click('.pageNav-jump--next >> visible=true')]);
    check('the 26th punishment is on page 2', await rows(mod).count(), 1);

    linkPlayer(userId('cl_other'), '44444444-4444-4444-8444-444444444444', 'Clean');
    await mod.goto(`${pub}members/${userId('cl_other')}/`);
    check('a linked member without punishments has no tab', await tab(mod).count(), 0);

    check('no JavaScript errors', [own, other, mod, guest].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql('DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment');
  }
});
