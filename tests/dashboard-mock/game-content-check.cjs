'use strict';
// UI integration against a SYNTHETIC API: does not download/execute Fabric or validate a ZIP.
const {chromium} = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path');
const base = process.env.MOCK_URL || 'http://127.0.0.1:8793';
const output = path.resolve(process.env.SMOKE_OUTPUT || '.tools/game-content-screens');
fs.mkdirSync(output,{recursive:true});
(async()=>{
  const browser = await chromium.launch({executablePath:process.env.CHROME_PATH || '/usr/bin/google-chrome',headless:true,args:['--no-sandbox']});
  const page = await browser.newPage({viewport:{width:1440,height:1000},reducedMotion:'reduce'});
  const issues = [], installRequests=[];
  page.on('pageerror',e=>issues.push(e.message));
  page.on('request',r=>{ if (r.method() === 'POST' && /\/game-servers\/mc-.*\/install$/.test(r.url())) installRequests.push(r.postDataJSON()); });
  try {
    await page.goto(base+'/#game-servers');
    await page.locator('#password').fill('demo'); await page.locator('#loginForm button[type=submit]').click();
    await page.locator('#gsCreate').click();
    await page.locator('#modalForm [name=software]').selectOption('fabric');
    await page.locator('#modalForm [name=source]').selectOption('download');
    await page.locator('#gsLoadReleases').click();
    await page.waitForFunction(()=>document.querySelector('#gsArtifact').textContent.includes('0.16.10/1.0.3'));
    assert.match(await page.locator('#modalForm').innerText(),/dependencies are downloaded by Fabric on first start/);
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm [name=name]').fill('Fabric test');
    await page.locator('#modalForm [name=port]').fill('25731');
    await page.locator('#gsSetupNext').click();
    await page.locator('#modalForm [name=acceptEula]').check();
    await page.locator('#gsSetupNext').click();
    await page.waitForFunction(()=>location.hash.includes('/overview'));
    await page.waitForFunction(()=>document.querySelector('#gsOverview').textContent.includes('fabric-unattended-v1'));
    assert.equal(installRequests.at(-1).build,'0.16.10/1.0.3');
    const id = await page.evaluate(()=>gs.selected);
    assert.equal(await page.evaluate(async id=>(await api('game-servers')).instances.find(i=>i.id===id).requested,id),false);
    await page.locator('#gsContentTab').click();
    await page.getByText('No mods or plugins installed.',{exact:true}).waitFor();
    const metadata = {id:'example',name:'Example <mod>',version:'1.2.3',kind:'fabric',environment:'server',depends:{minecraft:'1.21.4',fabricloader:'>=0.16.0'}};
    await page.locator('#gsContentUpload').setInputFiles({name:'Example.jar',mimeType:'application/java-archive',buffer:Buffer.from('PK\x03\x04\n'+JSON.stringify(metadata))});
    await page.locator('#modalForm button[value=ok]').click();
    await page.getByText('Example.jar.disabled',{exact:false}).waitFor();
    assert.match(await page.locator('#gsContentList').innerText(),/Disabled/);
    assert.equal(await page.locator('#gsContentList img').count(),0);
    await page.locator('[data-act=gsContentAction][data-op=enable]').click();
    await page.locator('#modalForm button[value=ok]').click();
    await page.locator('[data-act=gsContentAction][data-op=disable]').waitFor();
    assert.match(await page.locator('#gsContentList').innerText(),/Enabled/);
    await page.reload(); await page.locator('[data-act=gsContentAction][data-op=disable]').waitFor();
    assert.ok(page.url().endsWith('/content'));
    // A running server's files are read-only. Java installation and execution here are synthetic.
    await page.evaluate(async()=>{await api('game-servers/runtime',{method:'POST',body:{java:21}});});
    await page.waitForFunction(async()=>!(await api('game-servers')).pending);
    await page.locator('#gsDetailControls [data-op=start]').click();
    await page.waitForFunction(()=>document.querySelector('#gsContentUpload').disabled);
    assert.equal(await page.locator('[data-act=gsContentAction][data-op=disable]').isDisabled(),true);
    await page.waitForFunction(async()=>!(await api('game-servers')).pending);
    await page.locator('#gsDetailControls [data-op=stop]').click();
    await page.waitForFunction(()=>!document.querySelector('#gsContentUpload').disabled);
    for (const width of [1440,390,360]) {
      await page.setViewportSize({width,height:width===1440?1000:844});
      await page.screenshot({path:path.join(output,`content-${width}.png`),fullPage:true});
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth+1),false,`overflow ${width}`);
    }
    await page.evaluate(()=>{ localStorage.setItem('hd.lang','ar'); location.reload(); });
    await page.waitForFunction(()=>document.documentElement.dir==='rtl');
    await page.locator('[data-act=gsContentAction][data-op=disable]').waitFor();
    assert.match(await page.locator('#gsContentList').innerText(),/مفعّل/);
    assert.equal(await page.locator('[data-act=gsContentAction][data-op=disable]').innerText(),'تعطيل');
    assert.equal(await page.locator('#gsContentList pre').getAttribute('dir'),'ltr');
    await page.screenshot({path:path.join(output,'content-arabic-mobile.png'),fullPage:true});
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth+1),false);
    await page.evaluate(()=>{ localStorage.setItem('hd.lang','en'); location.reload(); });
    await page.locator('[data-act=gsContentAction][data-op=disable]').click();
    await page.locator('[data-act=gsContentAction][data-op=enable]').waitFor();
    await page.locator('[data-act=gsContentAction][data-op=delete]').click(); await page.locator('#modalForm button[value=ok]').click();
    await page.getByText('No mods or plugins installed.',{exact:true}).waitFor();
    assert.deepEqual(issues,[]);
    console.log('PASS: Fabric setup/component pin/provenance/no autostart; disabled content upload/escaped metadata/dependencies/enable/disable/remove; stopped-state locks; deep-link reload; 1440/390/360 and Arabic RTL; zero page errors. Synthetic API only.');
  } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exit(1);});
