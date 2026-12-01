// Signing up from /link: the guest choice page, the registration form, linking on sign-up, and the
// option that requires it. The forum's captcha and registration timer are switched off for the run.
const crypto = require('crypto');
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, pub, phrase, errorLogCount, text, shots } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
const NEW_USERS = ['cl_signup', 'cl_signup2', 'cl_signup3'];
const keyA = () => sql("SELECT api_key_id FROM xf_api_key WHERE title='CraftLink test A'");
const setOption = (name, value) => php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', name, value);
const newCode = (uuid, name, expires = 'UNIX_TIMESTAMP()+600') => {
  const code = crypto.randomBytes(16).toString('hex');
  sql(`DELETE FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${uuid}'`);
  sql(`INSERT INTO xf_mcn_craftlink_link_code VALUES ('${code}', '${uuid}', '${name}', ${keyA()}, ${expires})`);
  return code;
};
const linkUrl = code => `${pub}craftlink/link/${code}/`;
const shows = async (page, title) => (await text(page)).includes(phrase(title));
const fillRegistration = async (page, username) => {
  await page.fill('form[action*="register/register"] input[autocomplete=username]', username);
  await page.fill('form[action*="register/register"] input[autocomplete=email]', `${username}@example.test`);
  await page.fill('form[action*="register/register"] input[autocomplete=new-password]', 'devforum-local-signup');
  const accept = page.locator('form[action*="register/register"] input[name=accept]');
  if (await accept.count()) await accept.check({ force: true });
  await page.click('form[action*="register/register"] button[type=submit]');
  // The form submits in the background: wait for the completed page, or the error overlay.
  await Promise.race([
    page.waitForURL(/register\/complete/, { timeout: 15000 }),
    page.waitForSelector('.overlay-container.is-active', { timeout: 15000 }),
  ]).catch(() => {});
  await page.waitForTimeout(300);
};
const userIdOf = name => sql(`SELECT user_id FROM xf_user WHERE username='${name}'`);

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const oldCaptcha = sql("SELECT option_value FROM xf_option WHERE option_id='captcha'");
  const oldTimer = sql("SELECT option_value FROM xf_option WHERE option_id='registrationTimer'");
  setOption('captcha', '');
  setOption('registrationTimer', '0');
  for (const name of NEW_USERS) php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteUser', name);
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
    const signup = userIdOf('cl_signup');
    check('the account is created', signup !== '', true);
    check('it is linked to the Minecraft account', sql(`SELECT CONCAT(minecraft_uuid, ',', minecraft_name) FROM xf_mcn_craftlink_link WHERE user_id='${signup}'`), `${NOTCH},Notch`);
    check('the code is used up', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE code='${code}'`), '0');
    check('one linked job goes to the server that made the code', sql('SELECT CONCAT(job_type, \',\', target_api_key_id) FROM xf_mcn_craftlink_job'), `linked,${keyA()}`);

    // A code that expires while the visitor fills in the form.
    await page.close();
    page = await openPage(browser);
    code = newCode(JEB, 'jeb_');
    await page.goto(`${linkUrl(code)}register`);
    sql(`UPDATE xf_mcn_craftlink_link_code SET expiry_date=UNIX_TIMESTAMP()-1 WHERE code='${code}'`);
    await fillRegistration(page, 'cl_signup2');
    check('an expired code stops registration', await shows(page, 'mcn_craftlink_code_invalid'), true);
    check('no account is created', userIdOf('cl_signup2'), '');

    // Requiring sign-up from the game.
    setOption('mcnCraftlinkRequireLink', '1');
    await page.close();
    page = await openPage(browser);
    await page.goto(`${pub}register/`);
    check('with the option on, the form without a code tells people to use /link', await shows(page, 'mcn_craftlink_register_needs_link'), true);
    check('and shows no registration form', await page.locator('form[action*="register/register"]').count(), 0);
    code = newCode(JEB, 'jeb_');
    await page.goto(`${linkUrl(code)}register`);
    await fillRegistration(page, 'cl_signup3');
    check('with the option on, signing up from /link works', sql(`SELECT minecraft_uuid FROM xf_mcn_craftlink_link WHERE user_id='${userIdOf('cl_signup3')}'`), JEB);

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    setOption('mcnCraftlinkRequireLink', '0');
    setOption('captcha', oldCaptcha);
    setOption('registrationTimer', oldTimer);
    for (const name of NEW_USERS) php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteUser', name);
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
