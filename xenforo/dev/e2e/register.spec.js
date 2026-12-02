// Signing up from /link: the guest choice page, the registration form, linking on sign-up, and the
// option that requires it. The forum's captcha and registration timer are switched off for the run.
const { sql, check, idOf, launch, pub, userId, phrase, errorLogCount, text, openPage, shots, NOTCH, JEB, reset, dev, withOptions, newCode, linkUrl, shows, submitForm } = require('./lib');
const { test } = require('@playwright/test');
const NEW_USERS = ['cl_signup', 'cl_signup2', 'cl_signup3'];
const fillRegistration = async (page, username) => {
  await page.fill('form[action*="register/register"] input[autocomplete=username]', username);
  await page.fill('form[action*="register/register"] input[autocomplete=email]', `${username}@example.test`);
  await page.fill('form[action*="register/register"] input[autocomplete=new-password]', 'devforum-local-signup');
  const accept = page.locator('form[action*="register/register"] input[name=accept]');
  if (await accept.count()) await accept.check({ force: true });
  await submitForm(page, 'form[action*="register/register"]');
};

test('Signing up from /link', async () => {
  reset();
  for (const name of NEW_USERS) dev('deleteUser', name);
  // The captcha and the minimum time on the form would stop an automated sign-up.
  await withOptions({ captcha: '', registrationTimer: '0' }, async () => {
    const errorsBefore = errorLogCount();
    const browser = await launch();
    try {
      let page = await openPage(browser);
      let code = newCode(NOTCH, 'Notch');

      await page.goto(linkUrl(code));
      check('a logged-out visitor sees the Minecraft account', (await text(page)).includes('Notch'), true);
      check('they can log in or sign up', [await page.locator('.p-body a[href*="login"]').count() > 0,
        await page.locator(`.p-body a[href*="craftlink/link/${code}/register"]`).count()], [true, 1]);
      await shots(page, 'link_guest', linkUrl(code), 'cl_player');

      await page.click(`.p-body a[href*="craftlink/link/${code}/register"]`);
      await page.waitForLoadState('networkidle');
      check('sign up opens the registration form', page.url().includes('register'), true);
      check('the form says which Minecraft account will be linked', (await text(page)).includes('Notch') && (await text(page)).includes(phrase('mcn_craftlink_register_will_link').split(/[<{]/)[0].trim()), true);

      await fillRegistration(page, 'cl_signup');
      const signup = userId('cl_signup');
      check('the account is created', signup !== '', true);
      check('it is linked to the Minecraft account', sql(`SELECT CONCAT(minecraft_uuid, ',', minecraft_name) FROM xf_mcn_craftlink_link WHERE user_id='${signup}'`), `${NOTCH},Notch`);
      check('the code is used up', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE code='${code}'`), '0');
      check('one linked job goes to the server that made the code', sql('SELECT CONCAT(job_type, \',\', target_api_key_id) FROM xf_mcn_craftlink_job'), `linked,${idOf('CraftLink test A')}`);

      // A code that expires while the visitor fills in the form.
      await page.close();
      page = await openPage(browser);
      code = newCode(JEB, 'jeb_');
      await page.goto(`${linkUrl(code)}register`);
      sql(`UPDATE xf_mcn_craftlink_link_code SET expiry_date=UNIX_TIMESTAMP()-1 WHERE code='${code}'`);
      await fillRegistration(page, 'cl_signup2');
      check('an expired code stops registration', await shows(page, 'mcn_craftlink_code_invalid'), true);
      check('no account is created', userId('cl_signup2'), '');

      // Requiring sign-up from the game.
      await withOptions({ mcnCraftlinkRequireLink: '1' }, async () => {
        await page.close();
        page = await openPage(browser);
        await page.goto(`${pub}register/`);
        check('with the option on, the form without a code tells people to use /link', await shows(page, 'mcn_craftlink_register_needs_link'), true);
        check('and shows no registration form', await page.locator('form[action*="register/register"]').count(), 0);
        code = newCode(JEB, 'jeb_');
        await page.goto(`${linkUrl(code)}register`);
        await fillRegistration(page, 'cl_signup3');
        check('with the option on, signing up from /link works', sql(`SELECT minecraft_uuid FROM xf_mcn_craftlink_link WHERE user_id='${userId('cl_signup3')}'`), JEB);
      });

      check('no JavaScript errors', page.errors, []);
      check('no new server errors', errorLogCount(), errorsBefore);
    } finally {
      await browser.close();
      for (const name of NEW_USERS) dev('deleteUser', name);
    }
  });
});
