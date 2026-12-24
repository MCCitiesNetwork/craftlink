// Votes in the browser: the Top voters page, the widget, the profile, the criteria and the ACP page.
const { D, sql, check, apiCall, keyOf, launch, pub, acp, userId, phrase, errorLogCount, openPage, login, acpLogin,
  shots, NOTCH, JEB, reset, dev, withOptions, linkPlayer, shows, submitForm } = require('./lib');
const { test } = require('@playwright/test');
const { randomUUID } = require('crypto');
const VOTE_PAGE = 'https://example.test/vote/';
const uuidOf = n => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const vote = (uuid, name, site, ago = 0) => ({ id: randomUUID(), uuid, name, site, voted_at: Math.floor(Date.now() / 1000) - ago });
const report = votes => apiCall('POST', 'votes/batch', keyOf('CraftLink test A'), { votes });
const voters = page => page.$$eval('.block-body > .mcnCraftlinkVoters .mcnCraftlinkVoter', rows => rows.map(r => r.textContent.replace(/\s+/g, ' ').trim()));
const navLink = page => page.locator('.p-nav a[data-nav-id="mcnCraftlinkVotes"]').count();
const button = page => page.locator(`a.button[href="${VOTE_PAGE}"]`).count();

test('Votes on the forum', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const player = userId('cl_player'), other = userId('cl_other');
  const browser = await launch();
  try {
    const page = await openPage(browser), admin = await openPage(browser);
    await acpLogin(admin);
    const votesAcp = `${acp}craftlink-votes/`;

    // The reset also forgets that there ever were votes, which hides the navigation link.
    check('the first votes are accepted', (await report([vote(NOTCH, 'Notch', 'site-a')])).status, 200);
    await admin.goto(votesAcp);
    await admin.click('a[href*="craftlink-votes/reset"]');
    await admin.waitForSelector('.overlay form[action*="craftlink-votes/reset"]');
    await submitForm(admin, 'form[action*="craftlink-votes/reset"]');
    check('deleting all votes empties the tables', sql('SELECT (SELECT COUNT(*) FROM xf_mcn_craftlink_vote) + (SELECT COUNT(*) FROM xf_mcn_craftlink_vote_total) + (SELECT COUNT(*) FROM xf_mcn_craftlink_voter)'), '0');
    check('the ACP page says there are none', await shows(admin, 'mcn_craftlink_votes_none_received'), true);
    check('and offers nothing to delete', await admin.locator('a[href*="craftlink-votes/reset"]').count(), 0);

    await login(page, 'cl_player');
    await page.goto(`${pub}votes/`);
    check('without votes the page says so', await shows(page, 'mcn_craftlink_no_votes'), true);
    check('and has no navigation link', await navLink(page), 0);

    linkPlayer(player, NOTCH, 'Notch');
    linkPlayer(other, JEB, 'jeb_');
    check('votes are accepted', (await report([
      vote(NOTCH, 'Notch', 'site-a'), vote(NOTCH, 'Notch', 'site-b'), vote(JEB, 'jeb_', 'site-a'), vote(JEB, 'jeb_', 'Site C'),
      vote(uuidOf(1), 'Unlinked_Player', 'site-a'),
    ])).status, 200);

    // One vote that reaches eight servers at the same moment, each giving it an ID of its own.
    const copies = await Promise.all(Array.from({ length: 8 }, (_, i) =>
      apiCall('POST', 'votes/batch', keyOf(`CraftLink test ${'AB'[i % 2]}`), { votes: [vote(uuidOf(2), 'Everywhere', 'site-b')] })));
    check('every server gets an answer', copies.map(r => r.json.results.map(v => v.code)).flat().filter(code => code !== null), []);
    check('a vote sent to eight servers at once counts once', sql(`SELECT vote_count FROM xf_mcn_craftlink_voter WHERE minecraft_uuid='${uuidOf(2)}'`), '1');
    for (const t of ['vote', 'vote_total', 'voter']) sql(`DELETE FROM xf_mcn_craftlink_${t} WHERE minecraft_uuid='${uuidOf(2)}'`);

    await withOptions({ mcnCraftlinkVotePage: VOTE_PAGE }, async () => {
      await page.goto(`${pub}votes/`);
      check('the navigation has the link', await navLink(page), 1);
      check('equal counts share a rank', (await voters(page)).map(v => v.split(' ')[0]).join(), '1,1,3');
      check('each row has a name and a count', (await voters(page)).slice().sort(), ['1 Notch 2', '1 jeb_ 2', '3 Unlinked_Player 1']);
      check('a linked player links to their profile', await page.locator('.mcnCraftlinkVoter a').count(), 2);
      check('your own rank shows', (await page.textContent('.mcnCraftlinkOwnRank')).trim(), phrase('mcn_craftlink_votes_own').replace('{rank}', '1').replace('{votes}', '2'));
      check('your own row is marked', (await page.textContent('.mcnCraftlinkVoter.is-own')).includes('Notch'), true);
      check('the Vote button goes to the vote page', await button(page), 1);

      await page.click(`.tabs-tab:has-text("${phrase('mcn_craftlink_votes_last_month')}")`);
      await page.waitForURL(/period=last_month/);
      check('last month is empty', await voters(page), []);
      check('and has no rank of yours', await page.locator('.mcnCraftlinkOwnRank').count(), 0);
      await page.click(`.tabs-tab:has-text("${phrase('mcn_craftlink_votes_all')}")`);
      await page.waitForURL(/period=all/);
      check('all time lists everyone', (await voters(page)).length, 3);
      check('an unknown tab shows this month', [(await page.goto(`${pub}votes/&period=nonsense`)).status(), await page.locator(`.tabs-tab.is-active:has-text("${phrase('mcn_craftlink_votes_month')}")`).count()], [200, 1]);

      // Fifty to a page: 57 more players with one vote each.
      sql(`INSERT INTO xf_mcn_craftlink_voter (minecraft_uuid, minecraft_name, vote_count) VALUES ${Array.from({ length: 57 }, (_, i) => `('${uuidOf(100 + i)}', 'Voter_${i}', 1)`).join()}`);
      await page.goto(`${pub}votes/&period=all&page=2`);
      check('the second page has the rest', (await voters(page)).length, 10);
      check('their shared rank carries over', [...new Set((await voters(page)).map(v => v.split(' ')[0]))], ['3']);

      dev('makeWidget', 'top_voters');
      await page.goto(`${pub}forums/`);
      check('the widget lists this month', (await page.$$eval('.mcnCraftlinkVoters--small .mcnCraftlinkVoter', r => r.length)), 3);
      check('and has the Vote button', await button(page), 1);
      await shots(page, 'votes_widget', `${pub}forums/`, 'cl_player');
      await shots(page, 'votes', `${pub}votes/&period=all`, 'cl_player');

      await page.goto(`${pub}members/${player}/`);
      const pairs = await page.$$eval('.memberHeader dl.pairs, .block dl.pairs', els => els.map(e => e.textContent.replace(/\s+/g, ' ').trim()));
      check('the profile shows this month', pairs.includes(`${phrase('mcn_craftlink_votes_this_month')} 2`), true);
      check('and the total', pairs.includes(`${phrase('mcn_craftlink_votes_total')} 2`), true);
      await shots(page, 'votes_profile', `${pub}members/${player}/`, 'cl_player');
    });
    await page.goto(`${pub}votes/`);
    check('without a vote page there is no button', await page.locator('.p-title-pageAction .button--cta').count(), 0);

    // An admin sees the sites, and can use votes in a promotion.
    await admin.goto(votesAcp);
    check('it is in the navigation', await admin.locator('.p-nav a[href*="craftlink-votes"]').count(), 1);
    check('it lists each site as it was sent', (await admin.$$eval('.dataList-row:not(.dataList-row--header) .dataList-cell:first-child', c => c.map(e => e.textContent.trim()))).sort(), ['Site C', 'site-a', 'site-b']);
    await admin.screenshot({ path: `${D}/shots/acp_votes.png` });
    await admin.setViewportSize({ width: 390, height: 900 });
    await admin.screenshot({ path: `${D}/shots/acp_votes_390.png` });
    await admin.setViewportSize({ width: 1280, height: 900 });

    await admin.goto(`${acp}user-group-promotions/add`);
    await admin.fill('input[name=title]', 'CraftLink test voters');
    await admin.locator('input[name="extra_user_group_ids[]"]').first().check({ force: true });
    await admin.click(`.tabs-tab:has-text("${phrase('apply_this_promotion_while')}")`);
    const rule = 'user_criteria[mcn_craftlink_votes_recent]';
    await admin.check(`input[name="${rule}[rule]"]`, { force: true });
    await admin.fill(`input[name="${rule}[data][votes]"]`, '2');
    await admin.screenshot({ path: `${D}/shots/acp_votes_criteria.png`, fullPage: true });
    await submitForm(admin, 'form[action*="user-group-promotions/"]');
    check('a promotion stores the votes it needs', JSON.parse(sql("SELECT user_criteria FROM xf_user_group_promotion WHERE title='CraftLink test voters'")),
      [{ rule: 'mcn_craftlink_votes_recent', data: { votes: '2' } }]);

    check('no JavaScript errors', [...page.errors, ...admin.errors], []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dev('deleteWidget', 'top_voters');
    sql("DELETE FROM xf_user_group_promotion WHERE title='CraftLink test voters'");
  }
});
