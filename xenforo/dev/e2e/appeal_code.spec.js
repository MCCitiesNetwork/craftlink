// The code from a ban screen: typing it, then signing up, logging in, or appealing for another account.
const { D, sql, check, apiCall, keyOf, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, JEB, reset, dev, withOptions, linkPlayer, addPunishment, newCode, linkUrl, shows, submitForm, setGuestView, fillRegistration } = require('./lib');
const { test } = require('@playwright/test');

const mine = `${pub}appeals/`;
const now = Math.floor(Date.now() / 1000);
const NEW_USERS = ['cl_banned1', 'cl_banned2', 'cl_banned3', 'cl_rejected'];
const banScreenCode = async () => (await apiCall('POST', 'appeal-codes', keyOf('CraftLink test A'), { uuid: NOTCH, name: 'Notch' })).json.code;
const enter = async (page, code) => {
  await page.goto(mine);
  await page.waitForLoadState('networkidle');
  await page.fill('.mcnCraftlinkCodeForm input[name=code]', code);
  await submitForm(page, '.mcnCraftlinkCodeForm');
};
const appealButton = page => page.locator('.mcnCraftlinkPunishment').getByRole('link', { name: 'Appeal', exact: true });
const linkedTo = name => sql(`SELECT minecraft_uuid FROM xf_mcn_craftlink_link WHERE user_id='${userId(name)}'`);
const ban = () => addPunishment(1, { reason: 'Griefing', start_date: now - 100, end_date: now + 86400 * 30 });
const clean = () => {
  reset();
  for (const name of NEW_USERS) dev('deleteUser', name);
  sql("DELETE FROM xf_flood_check WHERE flood_action='mcn_craftlink_appeal'");
};
// Runs fn with appeals on and nothing in the way of an automated sign-up, then checks for errors.
const run = async (names, fn) => {
  clean();
  const errorsBefore = errorLogCount();
  const browser = await launch();
  const pages = [];
  try {
    for (const name of names) {
      const page = await openPage(browser);
      if (name) await login(page, name);
      pages.push(page);
    }
    await withOptions({ mcnCraftlinkAppeals: 1, mcnCraftlinkAppealForm: '0', captcha: '', registrationTimer: '0' }, () => fn(...pages, browser));
    check('no JavaScript errors', pages.flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    for (const name of NEW_USERS) dev('deleteUser', name);
  }
};

test('A banned player signs up or logs in with the code', () => run(['', 'cl_player'], async (guest, player, browser) => {
  setGuestView('unset');
  try {
    await shots(guest, 'appeal_code', mine, 'cl_player');
    await enter(guest, 'BBBB-BBBB');
    check('a wrong code is refused', await shows(guest, 'mcn_craftlink_appeal_code_wrong'), true);

    for (const [name, required] of [['cl_banned1', '0'], ['cl_banned2', '1']]) {
      await withOptions({ mcnCraftlinkRequireLink: required }, async () => {
        const page = await openPage(browser);
        await enter(page, (await banScreenCode()).toLowerCase());
        check(`${name}: the code opens the page that links the account, on a private forum`, page.url().includes('craftlink/link/'), true);
        await page.click('.p-body a[href*="/register"]');
        await page.waitForLoadState('networkidle');
        await fillRegistration(page, name);
        check(`${name}: signing up links the Minecraft account`, linkedTo(name), NOTCH);
        check(`${name}: it leads to Appeals`, page.url().includes('appeals/'), true);
        check(`${name}: which says the ban isn't there yet`, await shows(page, 'mcn_craftlink_ban_not_here_yet'), true);
        if (required === '0') await page.screenshot({ path: `${D}/shots/appeal_just_banned.png` });
        ban();
        await page.reload();
        check(`${name}: the ban can be appealed before the email address is confirmed`, await appealButton(page).count(), 1);
        check(`${name}: no JavaScript errors`, page.errors, []);
        await page.close();
        sql('DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment');
      });
    }

    ban();
    await enter(guest, await banScreenCode());
    await Promise.all([guest.waitForNavigation(), guest.click('.p-body a[href*="login"]')]);
    await guest.fill('.p-body input[name=login]', 'cl_player');
    await guest.fill('.p-body input[name=password]', 'devforum-local');
    await Promise.all([guest.waitForNavigation(), guest.press('.p-body input[name=password]', 'Enter')]);
    await Promise.all([guest.waitForNavigation(), guest.click('.p-body button[type=submit]')]);
    check('logging in and confirming links the account', linkedTo('cl_player'), NOTCH);
    check('and leads to the ban', [guest.url().includes('appeals/'), await appealButton(guest).count()], [true, 1]);
  } finally {
    setGuestView('allow');
  }
}));

test('A member linked to another account appeals with the code', () => run(['cl_other'], async other => {
  linkPlayer(userId('cl_other'), JEB, 'jeb_');
  await enter(other, await banScreenCode());
  check('before the ban arrives, the page says so', await shows(other, 'mcn_craftlink_ban_not_here_yet'), true);
  const page = other.url();
  ban();
  await shots(other, 'appeal_other', page, 'cl_other');
  await other.goto(page);
  await other.waitForLoadState('networkidle');
  await appealButton(other).click();
  await other.locator('.overlay-container.is-active textarea[name=message]').fill('That was my brother.');
  await Promise.all([other.waitForNavigation(), other.locator('.overlay-container.is-active button[type=submit]').click()]);
  check('the appeal opens', /appeals\/\d+\/$/.test(other.url()), true);
  check('the member stays linked to their own account', linkedTo('cl_other'), JEB);
  await other.goto(page);
  check('the code is used up', await shows(other, 'mcn_craftlink_code_invalid'), true);

  if (sql("SELECT COUNT(*) FROM xf_addon WHERE addon_id='Snog/Forms' AND active=1") === '0') return;
  sql("DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; DELETE FROM xf_flood_check WHERE flood_action='mcn_craftlink_appeal'");
  const made = JSON.parse(dev('makeForm', 'CL code appeal', JSON.stringify([{ text: 'What happened?', type: 'text', error: 'Say what happened.' }, { text: 'Cake image', type: 'file_upload' }])));
  try {
    await withOptions({ mcnCraftlinkAppealForm: made.form }, async () => {
      await enter(other, await banScreenCode());
      await Promise.all([other.waitForNavigation(), appealButton(other).click()]);
      await other.waitForLoadState('networkidle');
      await other.fill(`[name="question[${made.questions[0]}]"]`, 'My brother');
      const picture = await other.screenshot();
      const chooser = other.waitForEvent('filechooser');
      await other.locator('.js-attachmentUpload').click();
      await (await chooser).setFiles({ name: 'cake.png', mimeType: 'image/png', buffer: picture });
      await other.locator('.js-attachmentFile[data-attachment-id]').first().waitFor();
      await Promise.all([other.waitForNavigation(), other.locator('form[action*="appeals/create"] button[type=submit]').click()]);
      check('with a form and a file too', [/appeals\/\d+\/$/.test(other.url()), await other.locator('.mcnCraftlinkFiles a').count()], [true, 1]);
    });
  } finally {
    dev('deleteForm', made.form);
  }
}));

test('A code that goes bad while signing up, and a rejected account', () => run(['', ''], async (guest, spammer) => {
  let code = newCode(NOTCH, 'Notch');
  await guest.goto(`${linkUrl(code)}register`);
  await guest.waitForLoadState('networkidle');
  sql(`UPDATE xf_mcn_craftlink_link_code SET expiry_date=UNIX_TIMESTAMP()-1 WHERE code='${code}'`);
  for (const time of ['first', 'second']) {
    await fillRegistration(guest, 'cl_banned3');
    check(`the ${time} try is refused`, [await shows(guest, 'mcn_craftlink_code_invalid'), userId('cl_banned3')], [true, '']);
    await guest.goto(`${pub}register/`);
    await guest.waitForLoadState('networkidle');
  }
  await guest.screenshot({ path: `${D}/shots/register_bad_code.png` });
  await Promise.all([guest.waitForNavigation(), guest.click('.p-body .blockMessage a[href*="without_minecraft"]')]);
  await guest.waitForLoadState('networkidle');
  await fillRegistration(guest, 'cl_banned3');
  check('they can choose to sign up without it', [userId('cl_banned3') !== '', linkedTo('cl_banned3')], [true, '']);

  dev('rejectSignup', 'cl_rejected');
  code = newCode(NOTCH, 'Notch');
  await spammer.goto(`${linkUrl(code)}register`);
  await spammer.waitForLoadState('networkidle');
  await fillRegistration(spammer, 'cl_rejected');
  check('an account the spam check rejects is not linked', [sql("SELECT user_state FROM xf_user WHERE username='cl_rejected'"), linkedTo('cl_rejected')], ['rejected', '']);
  check('and leaves the code for its owner', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE code='${code}'`), '1');
}));
