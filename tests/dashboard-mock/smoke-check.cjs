// Optional browser QA for the smoked redesign. No production or node:test dependencies.
// HOST=0.0.0.0 node tests/dashboard-mock/server.cjs
// PLAYWRIGHT_MODULE=/path/to/playwright-core CHROME_PATH=/path/to/chrome node tests/dashboard-mock/smoke-check.cjs
// Uses simulated data only. Screens/reports default to ignored .tools/ui-qa/screens/.
'use strict';
const {chromium} = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const base = process.env.MOCK_URL || 'http://127.0.0.1:8787';
const output = path.resolve(process.env.SMOKE_OUTPUT || '.tools/ui-qa/screens');
const pages = ['overview', 'game-servers', 'modules', 'deploys', 'mail', 'files', 'databases', 'documents', 'network', 'wol', 'ir', 'domains', 'request-logs', 'ddns', 'firewall', 'port-forwarding', 'repeater', 'camera', 'cameras', 'cluster', 'desktop', 'battery', 'backups', 'ai', 'mcp', 'ssh', 'root', 'settings'];

(async () => {
  fs.mkdirSync(output, {recursive: true});
  const browser = await chromium.launch({executablePath: process.env.CHROME_PATH || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox']});
  const issues = [], checks = [];
  try {
    const context = await browser.newContext({viewport: {width: 1440, height: 1000}, colorScheme: 'light', reducedMotion: 'reduce'});
    const page = await context.newPage();
    page.on('pageerror', e => issues.push(e.message));
    // Do not overwrite a saved appearance with preferences shared by an earlier mock run.
    await page.route('**/api/ui/prefs', route => route.fulfill({status: 200, contentType: 'application/json', body: '{}'}));
    await page.goto(base);
    await page.locator('#password').fill('demo');
    await page.locator('#loginForm button[type=submit]').click();
    await page.locator('#ovServices .item').first().waitFor();
    assert.equal(await page.locator('html').getAttribute('data-skin'), 'homedroid-dark', 'dark must be the untouched default on a light OS');

    const measure = async name => {
      const m = await page.evaluate(() => ({width: innerWidth, scrollWidth: document.documentElement.scrollWidth,
        error: document.querySelector('#loadStatus').textContent.trim(),
        filters: [...document.querySelectorAll('.side,.top,.card,.wcard,dialog[open]')].filter(e => getComputedStyle(e).backdropFilter !== 'none').length}));
      checks.push({name, ...m});
      if (m.scrollWidth > m.width + 1 || m.error || m.filters) issues.push({name, ...m});
    };

    for (const width of [1440, 390, 360]) {
      await page.setViewportSize({width, height: width > 860 ? 1000 : 844});
      for (const tab of pages) {
        await page.evaluate(tab => { location.hash = tab; }, tab);
        await page.locator(`[data-view="${tab}"]`).waitFor({state: 'visible'});
        await page.waitForTimeout(140);
        await measure(`${tab}-${width}`);
        if ((width === 1440 || width === 390) && ['overview', 'modules', 'files', 'backups', 'settings', 'desktop'].includes(tab)) {
          await page.screenshot({path: path.join(output, `${tab}-${width}.png`)});
        }
      }
    }
    // Mobile navigation retains its modal semantics and keyboard dismissal.
    await page.locator('#navToggle').click();
    assert.equal(await page.locator('#navToggle').getAttribute('aria-expanded'), 'true');
    await page.keyboard.press('Escape');
    assert.equal(await page.locator('#navToggle').getAttribute('aria-expanded'), 'false');
    await page.setViewportSize({width: 1440, height: 1000});
    await page.keyboard.press('Control+k');
    await page.locator('#commandInput').fill('settings');
    await page.screenshot({path: path.join(output, 'command-palette.png')});
    await page.keyboard.press('Escape');

    // New style tokens must not break existing layouts, saved light/high-contrast/OLED choices.
    for (const shell of ['sidebar', 'rail', 'topbar', 'split', 'focus', 'kiosk']) {
      await page.evaluate(shell => { prefs.layout.shell = shell; applyAppearance(); location.hash = 'overview'; }, shell);
      await page.waitForTimeout(140);
      await measure(`layout-${shell}`);
    }
    for (const skin of ['homedroid-light', 'contrast-dark', 'oled']) {
      await page.evaluate(skin => { prefs.layout.shell = 'sidebar'; prefs.theme.mode = 'fixed'; prefs.theme.skin = skin; applyAppearance(); }, skin);
      await page.waitForTimeout(100);
      const m = await page.evaluate(() => ({width: innerWidth, scrollWidth: document.documentElement.scrollWidth}));
      checks.push({name: skin, ...m});
      if (m.scrollWidth > m.width + 1) issues.push({name: skin, ...m});
    }
    // Arabic and maximum supported font scale stress wrapping without changing user content.
    await page.setViewportSize({width: 390, height: 844});
    await page.evaluate(() => { prefs.theme.skin = 'homedroid-dark'; prefs.font.scale = 125; applyAppearance(); document.documentElement.dir = 'rtl'; location.hash = 'settings'; });
    await page.waitForTimeout(200);
    await measure('rtl-large-text');
    await page.screenshot({path: path.join(output, 'rtl-large-text.png')});
    await context.close();
    fs.writeFileSync(path.join(output, 'report.json'), JSON.stringify({checks, issues}, null, 2) + '\n');
    console.log(JSON.stringify({checks: checks.length, issues, output}, null, 2));
    assert.deepEqual(issues, []);
  } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
