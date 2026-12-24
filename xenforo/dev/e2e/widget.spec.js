// The server status widget: online and offline servers, the total, and servers that drop out.
const { sql, check, idOf, launch, pub, phrase, errorLogCount, openPage, shots, reset, dev } = require('./lib');
const { test } = require('@playwright/test');

test('The server status widget', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const aId = idOf('CraftLink test A'), bId = idOf('CraftLink test B'), quietId = idOf('CraftLink test no scope');
  sql('DELETE FROM xf_mcn_craftlink_server');
  sql(`INSERT INTO xf_mcn_craftlink_server (api_key_id, players_online, players_max, report_date) VALUES
    (${aId}, 5, 20, UNIX_TIMESTAMP()),
    (${bId}, 9, 50, UNIX_TIMESTAMP() - 120),
    (999999, 7, 10, UNIX_TIMESTAMP()),
    (${quietId}, 1, 10, UNIX_TIMESTAMP() - 2 * 86400)`);
  dev('makeWidget', 'status');
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await page.goto(`${pub}forums/`);
    const rows = await page.$$eval('.mcnCraftlinkServer', els => els.map(e => e.textContent.replace(/\s+/g, ' ').trim()));
    check('an online server shows its players', rows[0], 'CraftLink test A 5 / 20 players');
    check('a server silent for over a minute shows offline', rows[1], `CraftLink test B ${phrase('offline')}`);
    check('deleted keys and servers silent for a day drop out', rows.length, 2);
    check('the footer totals the players on online servers', (await page.textContent('.mcnCraftlinkServers .block-footer')).replace(/\s+/g, ' ').trim(), '5 players online');
    check('the online dot shows for online servers only', await page.$$eval('.mcnCraftlinkServer-dot', d => d.map(e => e.classList.contains('is-online'))), [true, false]);
    await shots(page, 'widget_status', `${pub}forums/`, 'cl_player');

    sql('DELETE FROM xf_mcn_craftlink_server');
    await page.goto(`${pub}forums/`);
    check('with no servers the widget hides', await page.locator('.mcnCraftlinkServers').count(), 0);

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dev('deleteWidget', 'status');
    sql('DELETE FROM xf_mcn_craftlink_server');
  }
});
