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
const NOTCH = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
const JEB = '853c80ef-3c37-49fd-aa49-938b674adae6';
// Clears and reseeds this add-on's test data.
const reset = () => execFileSync('zsh', [`${E}/reset.sh`], { env: { ...process.env, DF: D } });
// Calls a test helper in Dev.php: dev('makeUser', 'cl_temp').
const dev = (method, ...args) => php('call.php', `MinecraftCitiesNetwork\\craftlink\\Dev::${method}`, ...args);
const setOption = (name, value) => dev('setOption', name, value);
// Sets options for the length of fn, then puts back the values they had before.
const withOptions = async (options, fn) => {
  const before = {};
  for (const [name, value] of Object.entries(options)) {
    before[name] = sql(`SELECT option_value FROM xf_option WHERE option_id='${name}'`);
    setOption(name, value);
  }
  try {
    return await fn();
  } finally {
    for (const [name, value] of Object.entries(before)) setOption(name, value);
  }
};
const group = title => Number(dev('makeGroup', title));
const secondary = name => sql(`SELECT secondary_group_ids FROM xf_user WHERE username='${name}'`).split(',').filter(Boolean).map(Number).sort((a, b) => a - b);
const linkPlayer = (userIdValue, uuid, name) => sql(`INSERT INTO xf_mcn_craftlink_link (user_id, minecraft_uuid, minecraft_name, link_date) VALUES (${userIdValue}, '${uuid}', '${name}', UNIX_TIMESTAMP())`);
// A fresh /link code made by test server A, replacing any code for the same player.
const newCode = (uuid, name, expires = 'UNIX_TIMESTAMP()+600') => {
  const code = require('crypto').randomBytes(16).toString('hex');
  sql(`DELETE FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${uuid}'`);
  sql(`INSERT INTO xf_mcn_craftlink_link_code (code, minecraft_uuid, minecraft_name, api_key_id, expiry_date) VALUES ('${code}', '${uuid}', '${name}', ${idOf('CraftLink test A')}, ${expires})`);
  return code;
};
const linkUrl = code => `${pub}craftlink/link/${code}/`;
const shows = async (page, title) => (await text(page)).includes(phrase(title));
// Submits a form, reads that form's own reply, then waits for the page to act on it. A form XenForo
// sends in the background gets JSON: a redirect on success, or errors shown in an overlay. Returns that
// JSON, or null for a plain form, whose reply is the next page.
const submitForm = async (page, formSelector) => {
  const action = new URL(await page.getAttribute(formSelector, 'action'), page.url()).href;
  let replied;
  const reply = new Promise(resolve => { replied = resolve; });
  // Read in the route: once the page navigates, the browser has dropped the response body.
  const handler = async route => {
    if (route.request().method() !== 'POST') return route.continue();
    const response = await route.fetch();
    const body = await response.text();
    await route.fulfill({ response, body });
    replied(response.headers()['content-type'].includes('json') ? JSON.parse(body) : null);
  };
  await page.route(url => url.href === action, handler);
  const navigation = page.waitForNavigation().catch(error => error);
  await page.click(`${formSelector} button[type=submit]`);
  const json = await reply;
  await page.unroute(url => url.href === action, handler);
  if (!json || json.redirect) {
    const failed = await navigation;
    if (failed instanceof Error) throw failed;
  } else {
    await page.waitForSelector('.overlay-container.is-active');
  }
  await page.waitForLoadState('networkidle');
  return json;
};
const done = () => { console.log(fails ? `${fails} failed` : 'all passed'); process.exit(fails ? 1 : 0); };
module.exports = { D, E, sql, php, check, done, apiCall, keyOf, idOf, launch, pub, acp, userId, phrase,
  errorLogCount, text, openPage, login, acpLogin, shots, NOTCH, JEB, reset, dev, withOptions, group,
  secondary, linkPlayer, newCode, linkUrl, shows, submitForm };
