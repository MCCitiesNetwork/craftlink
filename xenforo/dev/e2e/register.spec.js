// Signing up from /link: the guest choice page, the registration form, linking on sign-up, and the
// option that requires it. The forum's captcha and registration timer are switched off for the run.
const { sql, check, idOf, launch, pub, userId, phrase, errorLogCount, text, openPage, shots, NOTCH, JEB, reset, dev, withOptions, newCode, linkUrl, linkPlayer, shows, submitForm } = require('./lib');
const { test } = require('@playwright/test');
const NEW_USERS = ['cl_signup', 'cl_signup2', 'cl_signup3', 'cl_signup4'];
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

      // The form was already open when the forum began requiring /link.
      await page.close();
      page = await openPage(browser);
      await page.goto(`${pub}register/`);
      await withOptions({ mcnCraftlinkRequireLink: '1' }, async () => {
        // It opens in an overlay, or as a full page when the form is sent before XenForo's form script has loaded.
        await fillRegistration(page, 'cl_signup2');
        check('submitting the form without a code shows how to join', await page.locator('.mcnCraftlinkJoin-steps > li').count(), 3);
        check('and creates no account', userId('cl_signup2'), '');

        // A code that expires while the visitor fills in the form, with the option on.
        code = newCode(JEB, 'jeb_');
        await page.goto(`${linkUrl(code)}register`);
        sql(`UPDATE xf_mcn_craftlink_link_code SET expiry_date=UNIX_TIMESTAMP()-1 WHERE code='${code}'`);
        await fillRegistration(page, 'cl_signup2');
        check('submitting with an expired code shows how to join', await page.locator('.mcnCraftlinkJoin-steps > li').count(), 3);
        check('and says the code has expired', await shows(page, 'mcn_craftlink_code_invalid'), true);
        check('and creates no account either', userId('cl_signup2'), '');
        await page.goto(`${pub}register/`);
        check('the reason shows only once', [await page.locator('.mcnCraftlinkJoin-steps > li').count(), await shows(page, 'mcn_craftlink_code_invalid')], [3, false]);

        // The Minecraft account is linked to someone else while the visitor fills in the form.
        code = newCode(JEB, 'jeb_');
        await page.goto(`${linkUrl(code)}register`);
        linkPlayer(userId('cl_player'), JEB, 'jeb_');
        await fillRegistration(page, 'cl_signup2');
        check('an account linked elsewhere meanwhile is named as the reason', [await page.locator('.mcnCraftlinkJoin-steps > li').count(), await shows(page, 'mcn_craftlink_already_linked_other')], [3, true]);
        check('and no account is created', userId('cl_signup2'), '');
        sql(`DELETE FROM xf_mcn_craftlink_link WHERE minecraft_uuid='${JEB}'`);

        // A member who opens Register and logs in from there goes on to the forum.
        const member = await openPage(browser);
        await member.goto(`${pub}register/`);
        await member.click('.mcnCraftlinkJoin-more a[href*="login"]');
        await member.waitForSelector('.p-body input[name=password]');
        await member.fill('.p-body input[name=login]', 'cl_player');
        await member.fill('.p-body input[name=password]', 'devforum-local');
        await Promise.all([member.waitForNavigation(), member.press('.p-body input[name=password]', 'Enter')]);
        check('logging in from How to join leads to the forum', [member.url().includes('register'), await member.getAttribute('html', 'data-logged-in')], [false, 'true']);
        await member.close();

        // Opening Register afresh shows how to join instead.
        await page.goto(`${pub}register/`);
        check('with the option on, the form without a code shows how to join', [(await page.textContent('h1')).trim(), await page.locator('.mcnCraftlinkJoin-steps > li').count()], [phrase('mcn_craftlink_join_title'), 3]);
        check('with no address or Discord link set, neither shows', await page.locator('.mcnCraftlinkJoin-address, .mcnCraftlinkJoin-more a[target]').count(), 0);
        check('and shows no registration form', await page.locator('form[action*="register/register"]').count(), 0);
        const registrationSetup = JSON.parse(sql("SELECT option_value FROM xf_option WHERE option_id='registrationSetup'"));
        await withOptions({ registrationSetup: JSON.stringify({ ...registrationSetup, enabled: '0' }) }, async () => {
          await page.goto(`${pub}register/`);
          check('with registration turned off, nobody is told how to join', [await shows(page, 'new_registrations_currently_not_being_accepted'), await page.locator('.mcnCraftlinkJoin-steps').count()], [true, 0]);
        });
        await withOptions({ mcnCraftlinkServerAddress: 'play.example.test', mcnCraftlinkDiscordUrl: 'https://discord.example.test/invite' }, async () => {
          await page.goto(`${pub}register/`);
          check('it shows the server address to copy', [(await page.textContent('.mcnCraftlinkJoin-address span')).trim(), await page.getAttribute('.mcnCraftlinkJoin-address button', 'data-copy-text')], ['play.example.test', 'play.example.test']);
          // A visitor's browser allows copying on a click. The headless one on CI needs to be told.
          await page.context().grantPermissions(['clipboard-write']);
          await page.click('.mcnCraftlinkJoin-address button');
          await page.waitForSelector('.flashMessage.is-active', { timeout: 10000 });
          check('Copy says it copied', (await page.textContent('.flashMessage.is-active')).trim(), phrase('mcn_craftlink_join_copied').replace('{address}', 'play.example.test'));
          check('it links to Discord', await page.locator('.mcnCraftlinkJoin-more a[href="https://discord.example.test/invite"]').count(), 1);
          await shots(page, 'join', `${pub}register/`, 'cl_player');
          // Browsers offer no clipboard on a plain http forum.
          const noClipboard = await openPage(browser);
          await noClipboard.addInitScript(() => Object.defineProperty(Navigator.prototype, 'clipboard', { get: () => undefined }));
          await noClipboard.goto(`${pub}register/`, { waitUntil: 'networkidle' });
          check('without a clipboard the address shows and Copy does not', [await noClipboard.isVisible('.mcnCraftlinkJoin-address span'), await noClipboard.isVisible('.mcnCraftlinkJoin-address button')], [true, false]);
          await noClipboard.close();
          // XenForo's own Register link opens in an overlay.
          await page.goto(pub);
          await page.click('.p-navgroup-link--register');
          await page.waitForSelector('.overlay-container.is-active');
          check('Register opens it in an overlay', await page.locator('.overlay-container.is-active .mcnCraftlinkJoin-steps > li').count(), 3);
        });
        code = newCode(JEB, 'jeb_');
        await page.goto(`${linkUrl(code)}register`);
        const submitted = page.waitForRequest(request => request.method() === 'POST' && request.url().includes('register/register'));
        await fillRegistration(page, 'cl_signup3');
        check('with the option on, signing up from /link works', sql(`SELECT minecraft_uuid FROM xf_mcn_craftlink_link WHERE user_id='${userId('cl_signup3')}'`), JEB);

        // The new member is logged in. Sending the same form again with another name must not make a second account.
        const form = await submitted;
        const again = await page.request.post(form.url(), {
          headers: { 'content-type': await form.headerValue('content-type'), 'x-requested-with': 'XMLHttpRequest' },
          data: form.postData().replaceAll('cl_signup3', 'cl_signup4'),
          maxRedirects: 0,
        });
        // XenForo redirects a form sent as a page, and names the address in JSON for one sent by its form script.
        const leadsTo = again.headers().location ?? (await again.json()).redirect;
        check('submitting the form again after signing up leads on to the forum', [leadsTo.startsWith(pub.split('index.php')[0]), leadsTo.includes('register')], [true, false]);
        check('and creates no second account', userId('cl_signup4'), '');
      });

      check('no JavaScript errors', page.errors, []);
      check('no new server errors', errorLogCount(), errorsBefore);
    } finally {
      await browser.close();
      for (const name of NEW_USERS) dev('deleteUser', name);
    }
  });
});
