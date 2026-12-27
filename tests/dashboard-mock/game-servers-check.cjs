'use strict';
// Optional real-browser workflow against a FRESH simulated server, never a production phone.
// HOST=0.0.0.0 PORT=8788 node tests/dashboard-mock/server.cjs
// PLAYWRIGHT_MODULE=/path/to/playwright-core CHROME_PATH=/path/to/chrome MOCK_URL=http://127.0.0.1:8788 node tests/dashboard-mock/game-servers-check.cjs
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const fs = require('node:fs'),
  path = require('node:path'),
  assert = require('node:assert/strict');
const base = process.env.MOCK_URL || 'http://127.0.0.1:8788';
const output = path.resolve(process.env.SMOKE_OUTPUT || '.tools/ui-qa/screens');
fs.mkdirSync(output, { recursive: true });
(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH || '/usr/bin/google-chrome',
    headless: true,
    args: ['--no-sandbox'],
  });
  const issues = [];
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 1000 }, reducedMotion: 'reduce' });
    page.on('pageerror', (e) => issues.push(e.message));
    await page.goto(base + '/#game-servers');
    await page.locator('#password').fill('demo');
    await page.locator('#loginForm button[type=submit]').click();
    await page.locator('#gsCreate').waitFor({ state: 'visible' });
    await page.locator('#gsCreate').click();
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm [name=name]').fill('Survival <test>');
    await page.locator('#modalForm [name=autoStart]').check();
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm [name=acceptEula]').check();
    await page.locator('#modalForm button[type=submit]').click();
    await page.locator('#modal').waitFor({ state: 'hidden' });
    await page.locator('#gsDetails a[href="#game-servers"]').click();
    await page.locator('#gsList article').waitFor();
    assert.equal(await page.locator('#gsList article').count(), 1);
    await page.locator('#gsCreate').click();
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm [name=name]').fill('Creative');
    await page.locator('#modalForm [name=port]').fill('25567');
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm button[type=submit]').click();
    await page.locator('#modal').waitFor({ state: 'hidden' });
    await page.locator('#gsDetails a[href="#game-servers"]').click();
    await page.waitForFunction(() => document.querySelectorAll('#gsList article').length === 2);
    let card = page.locator('#gsList article').first();
    assert.match(await card.innerText(), /Survival <test>/);
    await card.locator('[data-act=gsRuntime]').click();
    await page.locator('#modalForm button[value=ok]').click();
    await page.locator('#modal').waitFor({ state: 'hidden' });
    await page.waitForFunction(
      () =>
        document.querySelector('#gsList article [data-act=gsRuntime]').disabled &&
        document.querySelector('#gsList article [data-act=gsRuntime]').textContent.includes('installed'),
    );
    await card.locator('summary').click();
    const input = card.locator('[data-gs-jar]');
    await input.setInputFiles({
      name: 'server.jar',
      mimeType: 'application/java-archive',
      buffer: Buffer.from('PK\x03\x04Main-Class: Demo'),
    });
    await page.locator('#modalForm button[value=ok]').click();
    await page.waitForFunction(() => !document.querySelector('#gsList article [data-op=start]').disabled);
    await card.locator('[data-op=start]').click();
    await page.waitForFunction(() => document.querySelector('#gsList article .badge').dataset.readiness === 'ready');
    assert.equal(await card.locator('.badge').innerText(), 'Ready (server-reported)');
    assert.equal(await card.locator('[data-gs-jar]').isDisabled(), true);
    const instanceId = await card.locator('[data-act=gsSelect]').getAttribute('data-id');
    await card.locator('[data-act=gsDetails]').click();
    await page.locator('#gsOverview').waitFor({state: 'visible'});
    assert.ok(page.url().endsWith(`#game-servers/${instanceId}/overview`));
    assert.match(await page.locator('#gsOverview').innerText(), new RegExp(instanceId));
    await page.locator('#gsConsoleTab').click();
    await page.locator('#gsConsoleBox').waitFor({ state: 'visible' });
    await page.locator('#gsCommand').fill('unsent draft');
    await page.evaluate(() => renderGameServers());
    assert.equal(await page.locator('#gsCommand').inputValue(), 'unsent draft');
    await page.reload();
    await page.locator('#gsConsoleBox').waitFor({state: 'visible'});
    assert.ok(page.url().endsWith(`#game-servers/${instanceId}/console`));
    assert.equal(await page.locator('#gsConsoleName').innerText(), 'Survival <test>');
    await page.locator('#gsCommand').fill('say hello from browser');
    await page.locator('#gsSend').click();
    await page.waitForFunction(() => document.querySelector('#gsConsole').textContent.includes('hello from browser'));
    for (const width of [1440, 390, 360]) {
      await page.setViewportSize({ width, height: 1000 });
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `overflow ${width}`);
      await page.evaluate(() => { document.activeElement?.blur(); window.scrollTo(0, 0); });
      if (width !== 360)
        await page.screenshot({ path: path.join(output, `game-servers-${width}.png`), fullPage: true });
    }
    // A clean console exit must unlock files/settings without pressing the lifecycle Stop button.
    await page.locator('#gsCommand').fill('stop');
    await page.locator('#gsSend').click();
    await page.waitForFunction(() => document.querySelector('#gsList article .badge').dataset.processState === 'stopped');
    assert.equal(await card.locator('[data-act=gsEdit]').isEnabled(), true);
    assert.equal(await card.locator('[data-gs-jar]').isEnabled(), true);
    await page.locator('#gsDetails a[href="#game-servers"]').click();
    await card.locator('[data-act=gsEdit]').click();
    await page.locator('#modalForm [name=memoryMb]').fill('2048');
    await page.evaluate(() => renderGameServers());
    assert.equal(await page.locator('#modalForm [name=memoryMb]').inputValue(), '2048');
    await page.locator('#modalForm button[type=submit]').click();
    await page.locator('#modal').waitFor({ state: 'hidden' });
    await page.waitForFunction(() => document.querySelector('#gsList article').textContent.includes('2048 MB'));
    await card.locator('summary').click();
    await card.locator('[data-act=gsRemove]').click();
    await page.locator('#modalForm button[value=ok]').click();
    await page.waitForFunction(() => document.querySelectorAll('#gsList article').length === 1);
    await page.evaluate(id => { location.hash = `#game-servers/${id}/console`; }, instanceId);
    await page.locator('#gsMissing').waitFor({state: 'visible'});
    assert.equal(await page.locator('#gsConsoleBox').isHidden(), true);
    await page.locator('#gsMissing a').click();
    await page.locator('#gsMissing').waitFor({state: 'hidden'});
    await page.evaluate(() => {
      localStorage.setItem('hd.lang', 'pt-BR');
    });
    await page.reload();
    await page.locator('#gsCreate').waitFor({ state: 'visible' });
    assert.match(await page.locator('[data-view=game-servers] h1').innerText(), /Servidores de jogos/);
    assert.deepEqual(issues, []);
    console.log(
      'PASS: create two instances, install runtime, upload jar, start, server-reported readiness, console, widths 1440/390/360, clean console exit unlocks settings/jar, details/deep-link reload/draft isolation, edit form survives polling, remove recovery, PT-BR; zero page errors.',
    );
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
