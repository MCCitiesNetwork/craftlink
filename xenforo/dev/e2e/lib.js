// Shared helpers for this add-on's test scripts. The forum folder is five levels up:
// xenforo-dev/addons/craftlink/xenforo/dev/e2e
const path = require('path');
const { execFileSync } = require('child_process');
const D = process.env.DF || path.resolve(__dirname, '../../../../..');
const E = __dirname;
const sql = q => execFileSync('mariadb', ['--no-defaults', '-uroot', `--socket=${D}/db.sock`, 'xf', '-N', '-e', q]).toString().trim();
const php = (script, ...args) => execFileSync('php', [`${E}/${script}`, ...args.map(String)], { cwd: `${D}/www`, env: { ...process.env, DF: D } }).toString().trim();
let fails = 0;
const check = (n, a, e) => {
  const ok = JSON.stringify(a) === JSON.stringify(e);
  if (!ok) fails++;
  console.log((ok ? 'ok   ' : 'FAIL ') + n + (ok ? '' : `\n  expected ${JSON.stringify(e)}\n  actual   ${JSON.stringify(a)}`));
};
// Calls the add-on's API the way the plugin does: index.php?api/craftlink/<route>, JSON bodies.
const apiCall = async (method, route, key, body) => {
  const headers = key ? { 'XF-Api-Key': key } : {};
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(`http://127.0.0.1:8099/index.php?api/craftlink/${route}`,
    { method, headers, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch (e) {}
  return { status: r.status, json, text, code: json && json.errors ? json.errors[0].code : null };
};
const keyOf = title => sql(`SELECT api_key FROM xf_api_key WHERE title='${title}'`);
const idOf = title => sql(`SELECT api_key_id FROM xf_api_key WHERE title='${title}'`);
const launch = require('./browser');
const pub = 'http://127.0.0.1:8099/index.php?';
const acp = 'http://127.0.0.1:8099/admin.php?';
const userId = name => sql(`SELECT user_id FROM xf_user WHERE username='${name}'`);
// A missing phrase returns a marker no page contains, so a check can't pass on an empty string.
const phrase = title => sql(`SELECT phrase_text FROM xf_phrase WHERE language_id=0 AND title='${title}'`) || `[missing phrase ${title}]`;
const errorLogCount = () => Number(sql('SELECT COUNT(*) FROM xf_error_log'));
const text = async page => (await page.textContent('body')).replace(/\s+/g, ' ');
const openPage = async browser => {
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } });
  page.errors = [];
  page.on('pageerror', e => page.errors.push(e.message));
  return page;
};
const submitLogin = async page => Promise.all([page.waitForNavigation(), page.press('input[name=password]', 'Enter')]);
const login = async (page, user) => {
  await page.goto(pub + 'login/');
  await page.fill('.p-body input[name=login]', user);
  await page.fill('.p-body input[name=password]', 'devforum-local');
  await submitLogin(page);
};
const acpLogin = async page => {
  await page.goto(acp);
  await page.fill('input[name=login]', 'admin');
  await page.fill('input[name=password]', 'devforum-local');
  await submitLogin(page);
};
// Every width the workspace asks for, a full-width view, and dark mode. Look at each file afterwards.
const shots = async (page, name, url, username) => {
  const shot = async tag => page.screenshot({ path: `${D}/shots/${name}_${tag}.png`, fullPage: true });
  for (const width of [1280, 1600, 1920, 2560, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto(url);
    await page.waitForLoadState('networkidle');
    await shot(width);
  }
  await page.setViewportSize({ width: 2560, height: 900 });
  await page.goto(url);
  await page.waitForLoadState('networkidle');
  // Same effect as turning the forum's width limit off.
  await page.addStyleTag({ content: '[class$="-inner"]{max-width:none !important}' });
  await shot('fullwidth');
  sql(`UPDATE xf_user SET style_variation='alternate' WHERE username='${username}'`);
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto(url);
  await page.waitForLoadState('networkidle');
  await shot('dark');
  sql(`UPDATE xf_user SET style_variation='' WHERE username='${username}'`);
};
const done = () => { console.log(fails ? `${fails} failed` : 'all passed'); process.exit(fails ? 1 : 0); };
module.exports = { D, E, sql, php, check, done, apiCall, keyOf, idOf, launch, pub, acp, userId, phrase,
  errorLogCount, text, openPage, login, acpLogin, shots };
