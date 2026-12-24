// The ACP page that reads every punishment again.
const { D, sql, check, launch, acp, idOf, phrase, errorLogCount, openPage, acpLogin, reset, submitForm, shows } = require('./lib');
const { test } = require('@playwright/test');
const sync = () => sql("SELECT CONCAT_WS(',', cursor_start, cursor_id, instance_id, removal_held, read_started > 0) FROM xf_mcn_craftlink_punishment_sync");
const before = '1700000000,7,11111111-1111-4111-8111-111111111111,1,0';
const form = 'form[action*="craftlink-punishments/run"]';

test('Reading all punishments again from the ACP', async () => {
  reset();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);
    const url = `${acp}craftlink-punishments/`;

    check('the page opens', (await page.goto(url)).status(), 200);
    check('it is in the navigation', await page.locator('.p-nav a[href*="craftlink-punishments"]').count(), 1);
    check('its menu entry is selected', await page.locator('.is-active[data-navigation-id="mcnCraftlinkPunishments"]').count(), 1);
    check('before the first sync it says so', await shows(page, 'mcn_craftlink_punishments_no_sync'), true);
    check('and has no button', await page.locator(form).count(), 0);

    // The last sync was on 15 June 2025 at noon UTC; the lease ran out 90 seconds later.
    sql(`INSERT INTO xf_mcn_craftlink_punishment_sync (source, api_key_id, instance_id, lease_until, cursor_start, cursor_id, labels, read_started, removal_held)
      VALUES ('libertybans', ${idOf('CraftLink test A')}, '11111111-1111-4111-8111-111111111111', 1749988890, 1700000000, 7, '[]', 0, 1)`);
    await page.goto(url);
    check('it names the server that syncs', (await page.locator(form).textContent()).includes('CraftLink test A'), true);
    check('and when it last did', await page.locator(`${form} time`).getAttribute('data-timestamp'), '1749988800');
    check('it says when nothing was deleted, and why', await shows(page, 'mcn_craftlink_punishments_held'), true);
    check('no full read is running', await shows(page, 'mcn_craftlink_punishments_reading'), false);
    await page.screenshot({ path: `${D}/shots/acp_punishments.png` });
    await page.setViewportSize({ width: 390, height: 900 });
    await page.screenshot({ path: `${D}/shots/acp_punishments_390.png` });
    await page.setViewportSize({ width: 1280, height: 900 });

    await page.goto(`${url}run`);
    check('opening the run address changes nothing', sync(), before);

    await page.goto(url);
    check('the button says what it does', (await page.locator(`${form} button[type=submit]`).textContent()).trim(), phrase('mcn_craftlink_read_punishments_again'));
    await submitForm(page, form);
    check('the button starts from the beginning and ends the lease', sync(), '0,0,,0,1');
    check('back on the page, it says a read is running', await shows(page, 'mcn_craftlink_punishments_reading'), true);
    check('the warning is gone', await shows(page, 'mcn_craftlink_punishments_held'), false);
    check('the last sync still shows', await page.locator(`${form} time`).getAttribute('data-timestamp'), '1749988800');

    sql('UPDATE xf_mcn_craftlink_punishment_sync SET api_key_id=999999');
    check('it opens after the API key was deleted', (await page.goto(url)).status(), 200);

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    sql('DELETE FROM xf_mcn_craftlink_punishment_sync');
  }
});
