// Shared helpers for this add-on's test scripts. The forum folder is five levels up:
// xenforo-dev/addons/craftlink/xenforo/dev/e2e
const path = require('path');
const { execFileSync } = require('child_process');
const { expect } = require('@playwright/test');
const D = process.env.DF || path.resolve(__dirname, '../../../../..');
const E = __dirname;
// The forum's address, for a copy of the forum on another port.
const FORUM = process.env.FORUM_URL || 'http://127.0.0.1:8099';
// The character set is named because older clients pick one without emoji.
const sql = q => execFileSync('mariadb', ['--no-defaults', '--default-character-set=utf8mb4', '-uroot', `--socket=${D}/db.sock`, 'xf', '-N', '-e', q]).toString().trim();
const php = (script, ...args) => execFileSync('php', [`${E}/${script}`, ...args.map(String)], { cwd: `${D}/www`, env: { ...process.env, DF: D } }).toString().trim();
// A named check that lets the test carry on, so one run reports every broken check.
const check = (n, a, e) => expect.soft(a, n).toEqual(e);
// Calls the add-on's API the way the plugin does: index.php?api/craftlink/<route>, JSON bodies.
const apiCall = async (method, route, key, body, extraHeaders = {}) => {
  const headers = { ...(key ? { 'XF-Api-Key': key } : {}), ...extraHeaders };
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(`${FORUM}/index.php?api/craftlink/${route}`,
    { method, headers, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch (e) {}
  return { status: r.status, json, text, code: json && json.errors ? json.errors[0].code : null };
};
const keyOf = title => sql(`SELECT api_key FROM xf_api_key WHERE title='${title}'`);
const idOf = title => sql(`SELECT api_key_id FROM xf_api_key WHERE title='${title}'`);
const launch = require('./browser');
const pub = `${FORUM}/index.php?`;
const acp = `${FORUM}/admin.php?`;
const userId = name => sql(`SELECT user_id FROM xf_user WHERE username='${name}'`);
// A missing phrase returns a marker no page contains, so a check can't pass on an empty string.
const phrase = title => sql(`SELECT phrase_text FROM xf_phrase WHERE language_id=0 AND title='${title}'`) || `[missing phrase ${title}]`;
// Other work on this forum runs its own command-line scripts, whose errors aren't this add-on's.
const errorLogCount = () => Number(sql(`SELECT COUNT(*) FROM xf_error_log WHERE NOT (request_state LIKE '{"cli":%' AND request_state NOT LIKE '%craftlink%')`));
const text = async page => (await page.textContent('body')).replace(/\s+/g, ' ');
// Minecraft head images come from outside services; a blank image keeps the tests offline.
const HEAD_HOSTS = /^https:\/\/(mc-heads\.net|crafatar\.com|minotar\.net)\//;
const BLANK_PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=', 'base64');
const openPage = async browser => {
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } });
  // A missing element fails its test soon, instead of using up the whole test's time.
  page.setDefaultTimeout(15000);
  page.setDefaultNavigationTimeout(30000);
  page.errors = [];
  page.on('pageerror', e => page.errors.push(e.message));
  await page.route(HEAD_HOSTS, route => route.fulfill({ contentType: 'image/png', body: BLANK_PNG }));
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
// A stored punishment: by default a permanent ban of Notch by jeb_, a day ago.
const addPunishment = (id, values = {}) => {
  const row = { source: 'libertybans', source_id: id, punishment_type: 'ban', minecraft_uuid: NOTCH, minecraft_name: 'Notch', reason: 'Griefing',
    staff_uuid: JEB, staff_name: 'jeb_', start_date: Math.floor(Date.now() / 1000) - 86400, end_date: 0, is_lifted: 0, report_date: 1, ...values };
  const quoted = Object.values(row).map(v => typeof v === 'number' ? v : `'${v.replace(/[\\']/g, '\\$&')}'`);
  sql(`INSERT INTO xf_mcn_craftlink_punishment (${Object.keys(row).join(', ')}) VALUES (${quoted.join(', ')})`);
};
// A fresh /link code made by test server A, replacing any code for the same player.
const newCode = (uuid, name, expires = 'UNIX_TIMESTAMP()+600') => {
  const code = require('crypto').randomBytes(16).toString('hex');
  sql(`DELETE FROM xf_mcn_craftlink_link_code WHERE minecraft_uuid='${uuid}'`);
  sql(`INSERT INTO xf_mcn_craftlink_link_code (code, minecraft_uuid, minecraft_name, api_key_id, expiry_date) VALUES ('${code}', '${uuid}', '${name}', ${idOf('CraftLink test A')}, ${expires})`);
  return code;
};
const linkUrl = code => `${pub}craftlink/link/${code}/`;
const shows = async (page, title) => (await text(page)).includes(phrase(title));
// The queued jobs, one 'type,target key,uuid' line each.
const jobs = () => sql(`SELECT CONCAT(job_type, ',', target_api_key_id, ',', minecraft_uuid) FROM xf_mcn_craftlink_job`);
// A POST from the logged-in page, with its CSRF token, as a hand-made request would send it.
const postWithToken = async (page, url, fields = {}) => page.request.post(url, { form: { _xfToken: await page.getAttribute('html', 'data-csrf'), ...fields } });
// Submits a form and waits for that form's own reply, then for the page to act on it: the next page,
// or XenForo's error overlay. Fails if neither happens.
const submitForm = async (page, formSelector) => {
  const action = new URL(await page.getAttribute(formSelector, 'action'), page.url()).href;
  // Both outcomes are listened for before the click, so a fast one isn't missed.
  const outcome = Promise.race([
    page.waitForNavigation(),
    page.waitForSelector('.overlay-container.is-active'),
  ]);
  await Promise.all([
    page.waitForResponse(r => r.request().method() === 'POST' && r.url() === action),
    page.click(`${formSelector} button[type=submit]`),
  ]);
  await outcome;
  await page.waitForLoadState('networkidle');
};
// Whether guests may view the forum: 'allow' or 'unset'.
const setGuestView = value => {
  sql(`UPDATE xf_permission_entry SET permission_value='${value}' WHERE user_group_id=1 AND user_id=0 AND permission_group_id='general' AND permission_id='view'`);
  php('rebuild.php');
};
// Fills in the open registration form and sends it.
const fillRegistration = async (page, username) => {
  await page.fill('form[action*="register/register"] input[autocomplete=username]', username);
  await page.fill('form[action*="register/register"] input[autocomplete=email]', `${username}@example.test`);
  await page.fill('form[action*="register/register"] input[autocomplete=new-password]', 'devforum-local-signup');
  const accept = page.locator('form[action*="register/register"] input[name=accept]');
  if (await accept.count()) await accept.check({ force: true });
  await submitForm(page, 'form[action*="register/register"]');
};
module.exports = { D, E, sql, php, check, apiCall, keyOf, idOf, launch, pub, acp, userId, phrase,
  errorLogCount, text, openPage, login, acpLogin, shots, NOTCH, JEB, reset, dev, withOptions, group,
  secondary, linkPlayer, addPunishment, newCode, linkUrl, shows, submitForm, jobs, postWithToken, setGuestView, fillRegistration };
