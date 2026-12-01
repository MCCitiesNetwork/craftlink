// The Minecraft name and head beside posts, on profiles and in hover cards, and the image source option.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, login, pub, userId, phrase, errorLogCount, text, shots } = require('./lib');
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const NOTCH_HEX = NOTCH.replace(/-/g, '');
const setOption = (name, value) => php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::setOption', name, value);

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  const errorsBefore = errorLogCount();
  const player = userId('cl_player'), other = userId('cl_other');
  sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${player}, '${NOTCH}', 'Notch', UNIX_TIMESTAMP())`);
  const threadId = php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::makeThread', 'cl_player', 'CraftLink display test');
  const threadUrl = `${pub}threads/${threadId}/`;
  const browser = await launch();
  try {
    const page = await openPage(browser);
    const heads = async scope => page.$$eval(`${scope} img.mcnCraftlinkPlayer-head`, imgs => imgs.map(i => i.getAttribute('src')));

    await page.goto(threadUrl);
    check('the post shows the Minecraft name', (await page.textContent('.message-userDetails')).includes('Notch'), true);
    check('the post shows the head from mc-heads.net', await heads('.message-userDetails'), [`https://mc-heads.net/avatar/${NOTCH_HEX}/32`]);
    check('the head image loads', await page.waitForFunction(() => {
      const imgs = [...document.querySelectorAll('img.mcnCraftlinkPlayer-head')];
      return imgs.length > 0 && imgs.every(i => i.complete && i.naturalWidth > 0);
    }, null, { timeout: 15000 }).then(() => true, () => false), true);
    // Logged in, so the dark screenshot uses the member's dark style.
    const member = await openPage(browser);
    await login(member, 'cl_player');
    await shots(member, 'display_thread', threadUrl, 'cl_player');
    await member.close();

    await page.goto(`${pub}members/${player}/`);
    check('the profile shows the name and a larger head', [(await page.textContent('.memberHeader')).includes('Notch'), await heads('.memberHeader')],
      [true, [`https://mc-heads.net/avatar/${NOTCH_HEX}/48`]]);
    await page.waitForLoadState('networkidle');
    await page.screenshot({ path: `${D}/shots/display_profile.png`, fullPage: true });

    await page.goto(`${pub}members/${player}/tooltip`);
    check('the hover card shows the name and head', [(await text(page)).includes('Notch'), (await heads('body')).length], [true, 1]);

    await page.goto(`${pub}members/${other}/`);
    check('an unlinked member shows no head', (await heads('.memberHeader')).length, 0);

    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='' WHERE user_id=${player}`);
    await page.goto(threadUrl);
    check('a blank name shows "Minecraft account"', (await page.textContent('.message-userDetails')).includes(phrase('mcn_craftlink_minecraft_account')), true);
    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='Notch' WHERE user_id=${player}`);

    try {
      setOption('mcnCraftlinkHeadSource', 'crafatar');
      await page.goto(threadUrl);
      check('Crafatar can be chosen', await heads('.message-userDetails'), [`https://crafatar.com/avatars/${NOTCH_HEX}?size=32&overlay`]);
      setOption('mcnCraftlinkHeadSource', 'custom');
      setOption('mcnCraftlinkHeadCustom', 'https://heads.example/{uuid_dashed}/{size}.png');
      await page.goto(threadUrl);
      check('a custom pattern fills in the UUID and size', await heads('.message-userDetails'), [`https://heads.example/${NOTCH}/32.png`]);
      setOption('mcnCraftlinkHeadCustom', '');
      await page.goto(threadUrl);
      check('an empty custom pattern falls back to mc-heads.net', await heads('.message-userDetails'), [`https://mc-heads.net/avatar/${NOTCH_HEX}/32`]);
    } finally {
      setOption('mcnCraftlinkHeadSource', 'mcheads');
      setOption('mcnCraftlinkHeadCustom', '');
    }

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteThread', threadId);
    sql('DELETE FROM xf_mcn_craftlink_link');
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
