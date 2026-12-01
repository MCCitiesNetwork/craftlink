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
const done = () => { console.log(fails ? `${fails} failed` : 'all passed'); process.exit(fails ? 1 : 0); };
module.exports = { D, E, sql, php, check, done };
