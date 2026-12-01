// The link page: log in, confirm, and every way a link can be refused.
const crypto = require('crypto');
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, pub, userId, phrase, errorLogCount, text, shots } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
const keyA = () => sql("SELECT api_key_id FROM xf_api_key WHERE title='CraftLink test A'");
const newCode = (uuid, name, expires = 'UNIX_TIMESTAMP()+600') => {
  const code = crypto.randomBytes(16).toString('hex');
  sql(`DELETE FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${uuid}'`);
  sql(`INSERT INTO xf_mcn_craftlink_link_code VALUES ('${code}', '${uuid}', '${name}', ${keyA()}, ${expires})`);
  return code;
};
const linkUrl = code => `${pub}craftlink/link/${code}/`;
const shows = async (page, title) => (await text(page)).includes(phrase(title));
const confirm = page => Promise.all([page.waitForNavigation(), page.click('.p-body button[type=submit]')]);
const setLinkPermission = value => {
  sql(`UPDATE xf_permission_entry SET permission_value='${value}' WHERE user_group_id=2 AND user_id=0 AND permission_group_id='mcnCraftlink' AND permission_id='link'`);
  php('rebuild.php');
};

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    let code = newCode(NOTCH, 'Notch');

    await page.goto(linkUrl(code));
    await Promise.all([page.waitForNavigation(), page.click('.p-body a[href*="login"]')]);
    check('a logged-out visitor who picks Log in gets the login form', await page.locator('.p-body input[name=password]').count(), 1);
    await page.fill('.p-body input[name=login]', 'cl_player');
    await page.fill('.p-body input[name=password]', 'devforum-local');
    await Promise.all([page.waitForNavigation(), page.press('.p-body input[name=password]', 'Enter')]);
    check('after logging in the player is back on the link page', page.url().includes(`craftlink/link/${code}/`), true);
    check('the page names the Minecraft account', (await text(page)).includes('Notch'), true);
    await shots(page, 'link_confirm', linkUrl(code), 'cl_player');

    await confirm(page);
    const player = userId('cl_player');
    check('the link is saved', sql('SELECT CONCAT(user_id, \',\', minecraft_uuid, \',\', minecraft_name) FROM xf_mcn_craftlink_link'), `${player},${NOTCH},Notch`);
    check('the code is used up', sql(`SELECT COUNT(*) FROM xf_mcn_craftlink_link_code WHERE code='${code}'`), '0');
    check('one linked job is queued for the server that made the code',
      sql('SELECT CONCAT(job_type, \',\', target_api_key_id, \',\', minecraft_uuid) FROM xf_mcn_craftlink_job'), `linked,${keyA()},${NOTCH}`);
    const payload = sql('SELECT payload FROM xf_mcn_craftlink_job');
    check('the job carries the forum account', payload ? JSON.parse(payload) : null,
      { forum_user_id: Number(player), forum_username: 'cl_player' });
    check('the player sees that it worked', await shows(page, 'mcn_craftlink_linked_message'), true);

    await page.goto(linkUrl(newCode(JEB, 'jeb_', 'UNIX_TIMESTAMP()-1')));
    check('an expired code is refused', await shows(page, 'mcn_craftlink_code_invalid'), true);
    await page.goto(linkUrl('0'.repeat(32)));
    check('an unknown code is refused', await shows(page, 'mcn_craftlink_code_invalid'), true);
    await page.goto(linkUrl(newCode(JEB, 'jeb_')));
    check('a forum account that is already linked is refused', await shows(page, 'mcn_craftlink_already_linked_you'), true);

    sql('DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_job');
    await page.goto(linkUrl(newCode(JEB, 'jeb_')));
    // Someone else links the same Minecraft account while this page is open.
    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_other')}, '${JEB}', 'jeb_', UNIX_TIMESTAMP())`);
    await confirm(page);
    check('a Minecraft account linked elsewhere meanwhile is refused', await shows(page, 'mcn_craftlink_already_linked_other'), true);
    check('nothing is queued for a refused link', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_job'), '0');

    setLinkPermission('unset');
    try {
      await page.goto(linkUrl(newCode(NOTCH, 'Notch')));
      check('a member without the link permission is refused', await shows(page, 'do_not_have_permission'), true);
    } finally {
      setLinkPermission('allow');
    }

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
