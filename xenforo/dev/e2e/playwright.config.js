// The add-on's browser and HTTP tests. They share one forum and its test accounts, so they run
// one at a time; each test resets its own data first, so a retry starts clean.
const path = require('path');
const { defineConfig } = require('@playwright/test');
const D = process.env.DF || path.resolve(__dirname, '../../../../..');

module.exports = defineConfig({
  testDir: __dirname,
  testMatch: '*.spec.js',
  workers: 1,
  fullyParallel: false,
  retries: process.env.CI ? 1 : 0,
  timeout: 180000,
  reporter: [['list'], ['html', { open: 'never', outputFolder: path.join(D, 'logs/craftlink-e2e-report') }]],
  outputDir: path.join(D, 'logs/craftlink-e2e-results'),
});
