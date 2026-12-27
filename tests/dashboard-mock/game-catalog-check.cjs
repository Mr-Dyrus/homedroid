'use strict';
// Real-browser UI checks against synthetic metadata/downloads, never executes Minecraft.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path');
const base = process.env.MOCK_URL || 'http://127.0.0.1:8792';
const output = path.resolve(process.env.SMOKE_OUTPUT || '.tools/game-catalog-screens');
fs.mkdirSync(output, { recursive: true });
(async () => {
  const browser = await chromium.launch({executablePath: process.env.CHROME_PATH || '/usr/bin/google-chrome', headless:true, args:['--no-sandbox']});
  const page = await browser.newPage({viewport:{width:1440,height:1000}, reducedMotion:'reduce'});
  const issues = [], catalogRequests = [];
  page.on('pageerror', e => issues.push(e.message));
  page.on('request', r => { if (r.url().includes('/game-servers/catalog/')) catalogRequests.push(r.url()); });
  try {
    await page.goto(base + '/#game-servers');
    await page.locator('#password').fill('demo'); await page.locator('#loginForm button[type=submit]').click();
    await page.locator('#gsCreate').click();
    assert.equal(catalogRequests.length, 0, 'opening wizard never fetches a provider');
    await page.locator('#modalForm [name=source]').selectOption('download');
    await page.locator('#gsSetupNext').click();
    assert.match(await page.locator('#gsSetupStatus').innerText(), /Load and select/);
    let mode = 'error';
    await page.route('**/game-servers/catalog/paper?refresh=1', route => {
      if (mode === 'error') return route.fulfill({status:502,contentType:'application/json',body:JSON.stringify({error:'Provider temporarily unavailable'})});
      if (mode === 'empty') return route.fulfill({contentType:'application/json',body:JSON.stringify({software:'paper',versions:[]})});
      return route.continue();
    });
    await page.locator('#gsLoadReleases').click();
    await page.getByText('Provider temporarily unavailable', {exact:true}).waitFor();
    assert.equal(await page.locator('#modalForm [name=version]').isDisabled(), true);
    mode = 'empty'; await page.locator('#gsLoadReleases').click();
    await page.getByText('No supported releases returned. Try refreshing or upload a trusted jar.', {exact:true}).waitFor();
    mode = 'success'; await page.locator('#gsLoadReleases').click();
    await page.waitForFunction(() => document.querySelector('#gsArtifact').textContent.includes('SHA-256'));
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm [name=name]').fill('Verified Paper <demo>');
    await page.locator('#modalForm [name=port]').fill('25570');
    await page.evaluate(() => renderGameServers());
    assert.equal(await page.locator('#modalForm [name=name]').inputValue(), 'Verified Paper <demo>');
    await page.locator('#modalForm [name=java]').selectOption('17');
    await page.locator('#gsSetupNext').click();
    assert.equal(await page.locator('#modalForm [name=acceptEula]').isChecked(), false);
    await page.locator('#gsSetupNext').click();
    await page.getByText('Accept the EULA and select a compatible Java runtime before downloading.', {exact:true}).waitFor();
    await page.locator('#modalForm [name=acceptEula]').check();
    await page.locator('#gsSetupNext').click();
    assert.equal(await page.locator('#modal').isVisible(), true, 'incompatible Java cannot submit');
    await page.locator('#gsSetupBack').click(); await page.locator('#modalForm [name=java]').selectOption('21'); await page.locator('#gsSetupNext').click();
    await page.screenshot({path:path.join(output,'setup-review-desktop.png'),fullPage:true});
    await page.locator('#gsSetupNext').click(); await page.locator('#modal').waitFor({state:'hidden'});
    await page.waitForFunction(() => document.querySelector('#gsOverview')?.textContent.includes('1.21.4'));
    assert.match(await page.locator('#gsDetailName').innerText(), /Verified Paper <demo>/);
    assert.equal(await page.locator('#gsDetailControls [data-act=gsInstall]').isDisabled(), true);
    const id = (await page.url()).split('/').at(-2);
    const detail = await page.evaluate(async id => (await api('game-servers')).instances.find(i=>i.id === id), id);
    assert.equal(detail.hasJar, true); assert.equal(detail.requested, false); assert.equal(detail.state, 'stopped');
    assert.equal(detail.installed.software, 'paper'); assert.equal(detail.installed.algorithm, 'SHA-256');
    // Back-to-library and selected detail are separate, bounded layouts.
    await page.locator('#gsDetails a[href="#game-servers"]').click();
    await page.locator('#gsList').waitFor({state:'visible'});
    await page.screenshot({path:path.join(output,'library-desktop.png'),fullPage:true});
    // Late Paper response must not overwrite a later Vanilla selection.
    await page.locator('#gsCreate').click(); await page.locator('#modalForm [name=source]').selectOption('download');
    let deferred, ready; const readyPromise = new Promise(resolve => { ready = resolve; });
    await page.unroute('**/game-servers/catalog/paper?refresh=1');
    await page.route('**/game-servers/catalog/paper?refresh=1', route => { deferred = route; ready(); });
    await page.locator('#gsLoadReleases').click();
    await readyPromise;
    assert.ok(deferred);
    await page.locator('#modalForm [name=software]').selectOption('vanilla'); await page.locator('#gsLoadReleases').click();
    await page.waitForFunction(() => document.querySelector('#gsArtifact').textContent.includes('vanilla'));
    await deferred.fulfill({contentType:'application/json',body:JSON.stringify({software:'paper',versions:['9.9.9']})});
    assert.equal(await page.locator('#modalForm [name=software]').inputValue(), 'vanilla');
    assert.equal(await page.locator('#modalForm [name=version]').inputValue(), '1.21.4');
    assert.match(await page.locator('#gsArtifact').innerText(), /SHA-1/);
    await page.locator('#gsSetupNext').click(); await page.locator('#modalForm [name=name]').fill('Verified Vanilla'); await page.locator('#modalForm [name=port]').fill('25571');
    await page.locator('#gsSetupNext').click(); await page.locator('#modalForm [name=acceptEula]').check();
    for (const width of [390,360]) {
      await page.setViewportSize({width,height:1000});
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth), `wizard overflow ${width}`);
      const footer = await page.locator('#gsSetupNext').boundingBox();
      assert.ok(footer && footer.y >= 0 && footer.y + footer.height <= 1000, `setup actions offscreen ${width}`);
    }
    await page.screenshot({path:path.join(output,'setup-review-mobile.png'),fullPage:true});
    await page.locator('#gsSetupNext').click(); await page.locator('#modal').waitFor({state:'hidden'});
    await page.waitForFunction(() => document.querySelector('#gsOverview')?.textContent.includes('1.21.4'));
    for (const width of [1440,390,360]) {
      await page.setViewportSize({width,height:1000});
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth), `details overflow ${width}`);
    }
    await page.screenshot({path:path.join(output,'details-mobile.png'),fullPage:true});
    await page.evaluate(()=>{document.documentElement.style.setProperty('--fs','1.5');});
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth), 'large-text overflow');
    await page.evaluate(()=>localStorage.setItem('hd.lang','ar')); await page.reload();
    await page.locator('#gsOverview').waitFor({state:'visible'});
    assert.equal(await page.locator('html').getAttribute('dir'), 'rtl');
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth), 'RTL overflow');
    await page.screenshot({path:path.join(output,'details-arabic-mobile.png'),fullPage:true});
    assert.deepEqual(issues, []);
    console.log('PASS: explicit catalogue load; provider failure/empty/retry; no implicit EULA; compatible Java; polling-safe drafts; verified Paper/Vanilla mock installs never autostart; stale provider response isolation; library/workspace; 1440/390/360, large text, Arabic RTL; zero page errors.');
  } finally { await browser.close(); }
})().catch(e=>{console.error(e);process.exitCode=1;});
