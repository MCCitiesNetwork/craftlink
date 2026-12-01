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
const done = () => { console.log(fails ? `${fails} failed` : 'all passed'); process.exit(fails ? 1 : 0); };
module.exports = { D, E, sql, php, check, done, apiCall, keyOf, idOf };
