// Starts Chromium for the e2e scripts. Tries Playwright's own default first, and only
// if that fails uses a Chrome for Testing already in the Mac Playwright cache.
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const cachedChrome = () => {
  const cache = path.join(process.env.HOME || '', 'Library/Caches/ms-playwright');
  if (!fs.existsSync(cache)) return null;
  for (const dir of fs.readdirSync(cache).filter(d => /^chromium-\d+$/.test(d)).sort().reverse()) {
    const sub = fs.readdirSync(path.join(cache, dir)).find(d => d.startsWith('chrome'));
    const app = sub && fs.readdirSync(path.join(cache, dir, sub)).find(d => d.endsWith('.app'));
    if (app) return path.join(cache, dir, sub, app, 'Contents/MacOS/Google Chrome for Testing');
  }
  return null;
};

module.exports = async () => {
  try {
    return await chromium.launch();
  } catch (e) {
    const executablePath = cachedChrome();
    if (!executablePath) throw e;
    return chromium.launch({ executablePath });
  }
};
