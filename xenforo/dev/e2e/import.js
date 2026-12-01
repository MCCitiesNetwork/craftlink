// The import from the old add-on, against a fixture of its two xf_user columns. Installing the old
// add-on itself would need its third-party vendor folder and touch a forum other add-ons share.
const { execFileSync } = require('child_process');
const { sql, php, check, done, D, E, launch, openPage, acpLogin, acp, userId, phrase, errorLogCount, text } = require('./lib');
const U = { ok: 'aaaaaaaa-0000-4000-8000-000000000001', flat: 'AAAAAAAA000040008000000000000002',
  dup: 'aaaaaaaa-0000-4000-8000-000000000003', taken: 'aaaaaaaa-0000-4000-8000-000000000004',
  noname: 'aaaaaaaa-0000-4000-8000-000000000005' };
const PEOPLE = [['cl_imp_ok', U.ok, 'Alpha'], ['cl_imp_flat', U.flat, 'Bravo'], ['cl_imp_bad', 'not-a-uuid', 'Charlie'],
  ['cl_imp_dup1', U.dup, 'Delta'], ['cl_imp_dup2', U.dup, 'Delta'], ['cl_imp_taken', U.taken, 'Echo'],
  ['cl_imp_noname', U.noname, ''], ['cl_imp_blank', '', '']];
// The fixture matches the old add-on's final schema for these two columns.
const hasColumns = () => sql("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='xf' AND table_name='xf_user' AND column_name='ncms_uuid'") === '1';
const addFixture = () => sql("ALTER TABLE xf_user ADD COLUMN ncms_uuid varchar(36) NOT NULL DEFAULT '', ADD COLUMN ncms_username varchar(16) NOT NULL DEFAULT ''");
const dropFixture = () => { if (hasColumns()) sql('ALTER TABLE xf_user DROP COLUMN ncms_uuid, DROP COLUMN ncms_username'); };
const oldData = () => sql("SELECT GROUP_CONCAT(CONCAT(user_id, ':', ncms_uuid, ':', ncms_username) ORDER BY user_id) FROM xf_user WHERE ncms_uuid <> ''");
const links = () => sql("SELECT GROUP_CONCAT(CONCAT(u.username, ':', l.minecraft_uuid, ':', l.minecraft_name) ORDER BY u.username) FROM xf_mcn_craftlink_link l JOIN xf_user u USING (user_id) WHERE u.username LIKE 'cl\\_imp\\_%'");
const report = () => JSON.parse(php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::importReport') || 'null') || {};

(async () => {
  execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
  dropFixture();
  sql("DELETE FROM xf_data_registry WHERE data_key='mcnCraftlinkImport'");
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const page = await openPage(browser);
    await acpLogin(page);

    await page.goto(`${acp}craftlink-import/`);
    check('with no old data the page says so', (await text(page)).includes(phrase('mcn_craftlink_import_nothing')), true);

    addFixture();
    for (const [name] of PEOPLE) php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::makeUser', name);
    for (const [name, uuid, mcName] of PEOPLE) sql(`UPDATE xf_user SET ncms_uuid='${uuid}', ncms_username='${mcName}' WHERE username='${name}'`);
    sql(`INSERT INTO xf_mcn_craftlink_link VALUES (${userId('cl_player')}, '${U.taken}', 'Echo', UNIX_TIMESTAMP())`);
    const before = oldData();

    const runImport = async () => {
      await page.goto(`${acp}craftlink-import/`);
      await Promise.all([page.waitForNavigation(), page.click('form[action*="craftlink-import"] button[type=submit]')]);
      // The job runner's own URL names this page in _xfRedirect, so match the final page exactly.
      await page.waitForURL(/admin\.php\?craftlink-import\/?$/, { timeout: 60000 });
    };

    await runImport();
    check('valid links are imported and normalised; a blank name stays blank', links(), [
      'cl_imp_flat:aaaaaaaa-0000-4000-8000-000000000002:Bravo',
      `cl_imp_noname:${U.noname}:`,
      `cl_imp_ok:${U.ok}:Alpha`].join(','));
    const first = report();
    check('the report counts imports', [first.imported, first.already], [3, 0]);
    check('the report lists each problem with its reason',
      (first.problems || []).map(p => `${p.username}:${p.reason}`).sort(),
      ['cl_imp_bad:invalid', 'cl_imp_dup1:duplicate', 'cl_imp_dup2:duplicate', 'cl_imp_taken:linked_to_other']);
    check('the page shows the problems', (await text(page)).includes('cl_imp_dup2'), true);
    check('imported links run no on-link commands', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_job'), '0');
    check('the old data is untouched', oldData(), before);
    await page.screenshot({ path: `${D}/shots/acp_import.png`, fullPage: true });

    await runImport();
    const second = report();
    check('a second run imports nothing new', [second.imported, second.already, (second.problems || []).length], [0, 3, 4]);
    check('a second run changes no links', links().split(',').length, 3);
    check('the old data is still untouched', oldData(), before);

    check('no JavaScript errors', page.errors, []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dropFixture();
    sql("DELETE FROM xf_mcn_craftlink_link WHERE user_id IN (SELECT user_id FROM xf_user WHERE username LIKE 'cl\\_imp\\_%')");
    for (const [name] of PEOPLE) php('call.php', 'MinecraftCitiesNetwork\\craftlink\\Dev::deleteUser', name);
  }
  done();
})().catch(e => { console.error(e); process.exit(2); });
