'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const source = html.slice(html.indexOf('// ---- Game servers:'), html.indexOf('// ---- End game servers ----'));
function load(overrides = {}) {
  const actions = {},
    elements = new Map(),
    pages = [];
  const context = vm.createContext({
    ACT: actions,
    registerPage: (...a) => pages.push(a),
    node: null,
    tab: 'game-servers',
    location: {hash: '#game-servers'},
    history: {replaceState() {}},
    t: (s) => s,
    hostFor: () => 'phone.test',
    esc: (s) =>
      String(s ?? '')
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('"', '&quot;'),
    $: (s) => {
      if (!elements.has(s)) elements.set(s, { addEventListener() {} });
      return elements.get(s);
    },
    ...overrides,
  });
  vm.runInContext(source, context);
  return { context, actions, elements, pages };
}
test('game servers registers a lazy page and independent entry points without a new framework', () => {
  const { pages } = load();
  assert.equal(pages.length, 1);
  assert.equal(pages[0][0], 'game-servers');
  assert.equal(pages[0][2], 3000);
  assert.match(html, /href="#game-servers" data-tab="game-servers"/);
  assert.match(html, /data-view="game-servers"/);
  assert.match(
    fs.readFileSync('app/src/main/java/dev/homedroid/MainActivity.kt', 'utf8'),
    /home_game_servers.*DashboardActivity.open\(this, "game-servers"\)/,
  );
  assert.match(fs.readFileSync('app/src/main/java/dev/homedroid/DirectLinksCore.kt', 'utf8'), /"game-servers"/);
  assert.doesNotMatch(source, /iframe|setInterval|requestAnimationFrame|https?:\/\/.*\.js/);
});
test('instance cards escape server names and only enable start when provisioned and accepted', () => {
  const { context } = load();
  const cards = vm.runInContext(
    `gsCards({instances: [{id:'mc-a', name:'<img src=x onerror=bad()>', software:'paper', port:25566, memoryMb:1024, java:21, state:'stopped', canEdit:true, requested:false, acceptEula:false, hasJar:false, javaReady:false}]})`,
    context,
  );
  assert.match(cards, /&lt;img/);
  assert.doesNotMatch(cards, /<img/);
  assert.match(cards, /data-op="start"[^>]*disabled/);
  assert.match(cards, /data-op="stop"[^>]*disabled/);
  assert.match(cards, /phone.test:25566/);
  assert.match(cards, /translate="no"/);
  assert.match(cards, /data-gs-jar="mc-a"/);
  const busy = vm.runInContext(
    `gsCards({pending:'upload',instances:[{id:'mc-a',name:'A',software:'paper',port:25566,memoryMb:1024,java:21,state:'stopped',canEdit:true,requested:false,acceptEula:true,hasJar:true,javaReady:true}]})`,
    context,
  );
  assert.match(busy, /data-op="start"[^>]*disabled/);
});
test('form values preserve explicit consent and per-instance settings without shell commands', () => {
  const { context } = load();
  context.form = {
    elements: Object.fromEntries(
      Object.entries({ name: ' Survival ', software: 'vanilla', port: '25567', memoryMb: '768', java: '17' }).map(
        ([k, value]) => [k, { value }],
      ),
    ),
  };
  Object.assign(context.form.elements, {
    acceptEula: { checked: false },
    autoStart: { checked: false },
    restartOnCrash: { checked: true },
  });
  const value = JSON.parse(JSON.stringify(vm.runInContext('gsValues(form)', context)));
  assert.deepEqual(value, {
    name: 'Survival',
    software: 'vanilla',
    port: 25567,
    memoryMb: 768,
    java: 17,
    acceptEula: false,
    autoStart: false,
    restartOnCrash: true,
  });
});
test('lifecycle actions use the selected-phone API and recover after errors', async () => {
  const calls = [],
    errors = [];
  const { actions } = load({
    api: async (...args) => {
      calls.push(args);
      throw new Error('Busy');
    },
    toast: (...a) => errors.push(a),
    refresh: () => assert.fail('must not refresh after failure'),
  });
  const button = { dataset: { id: 'mc-a', op: 'stop' }, disabled: false };
  await actions.gsAction(button);
  assert.equal(calls[0][0], 'game-servers/mc-a/stop');
  assert.equal(calls[0][1].method, 'POST');
  assert.equal(button.disabled, false);
  assert.equal(errors[0][0], 'Busy');
});
test('game operations are behind admin authorization and reuse the serialized installer', () => {
  const backend = fs.readFileSync('app/src/main/java/dev/homedroid/GameServers.kt', 'utf8');
  const viewer = fs.readFileSync('app/src/main/java/dev/homedroid/ViewerAccessCore.kt', 'utf8');
  assert.doesNotMatch(viewer, /"game-servers"/);
  assert.match(backend, /ServerService.submitJob/);
  assert.match(backend, /ServerService.reconcileGameServers/);
  assert.match(backend, /r.bodyTo\(out\)/);
  assert.doesNotMatch(backend, /r\.body\b/);
  assert.match(backend, /ATOMIC_MOVE/);
  assert.match(backend, /stopped\(i\)/);
  assert.match(backend, /requested\(\) \/\/ Capture boot autostart/);
});

test('file controls require authoritative backend editability and stay locked during jobs', () => {
  const { context } = load();
  const card = (overrides, pending = null) => {
    context.data = { pending, instances: [{ id: 'mc-a', name: 'A', software: 'paper', port: 25566, memoryMb: 1024, java: 21,
      state: 'stopped', requested: false, canEdit: false, hasJar: true, javaReady: true, acceptEula: true, ...overrides }] };
    return vm.runInContext('gsCards(data)', context);
  };
  for (const cards of [card({}), card({ state: 'backoff' }), card({ canEdit: true }, 'start Minecraft server')]) {
    assert.match(cards, /data-gs-jar="mc-a"[^>]*disabled/);
    assert.match(cards, /data-act="gsEdit"[^>]*disabled/);
    assert.match(cards, /data-act="gsRemove"[^>]*disabled/);
  }
  const terminal = card({ canEdit: true });
  assert.doesNotMatch(terminal, /data-gs-jar="mc-a"[^>]*disabled/);
  assert.doesNotMatch(terminal, /data-act="gsEdit"[^>]*disabled/);
});

function mockGame() {
  const { handle } = require('./dashboard-mock/game-servers.cjs');
  const id = 'mc-' + 'a'.repeat(32);
  const instance = { id, name: 'A', software: 'paper', port: 25566, memoryMb: 1024, java: 21,
    state: 'stopped', requested: true, hasJar: true, acceptEula: true, autoStart: false, restartOnCrash: true };
  const p = { gameServers: { instances: [instance], java: new Set([21]), logs: { [id]: [] }, pending: null } };
  const jobs = [];
  const call = (method, seg = [], body = {}, raw = null, query = {}) => handle(p, method, seg, body, raw, new URLSearchParams(query),
    (status, message) => { throw Object.assign(new Error(message), { status }); }, (fn) => jobs.push(fn));
  return { id, instance, call, jobs };
}
test('mock terminal exits unlock direct edits and jar replacement without a separate Stop', () => {
  const { id, instance, call } = mockGame();
  assert.equal(call('PUT', [id], { name: 'Edited terminal instance' }).canEdit, true);
  assert.equal(instance.requested, false);
  assert.equal(call('POST', [id, 'jar'], {}, Buffer.from('PK Main-Class: Test')).ok, true);
  instance.state = 'running'; instance.requested = true;
  call('POST', [id, 'console'], { command: '/stop' });
  assert.equal(call('GET').instances[0].canEdit, true);
  assert.equal(instance.requested, false);
});
test('mock queued start/restart preserves intent during polling and blocks conflicting changes', () => {
  for (const action of ['start', 'restart']) {
    const { id, instance, call, jobs } = mockGame();
    assert.equal(call('POST', [id, action]).queued, true);
    for (let j = 0; j < 10; j++) assert.equal(call('GET').instances[0].requested, true);
    assert.throws(() => call('PUT', [id], { name: 'Unsafe' }), { status: 409 });
    assert.throws(() => call('POST', [id, 'jar'], {}, Buffer.from('PK Main-Class: Test')), { status: 409 });
    jobs.shift()();
    assert.equal(instance.state, 'running'); assert.equal(call('GET').instances[0].canEdit, false);
  }
});
test('mock crash backoff remains requested and rejects settings and uploads', () => {
  const { id, instance, call } = mockGame();
  instance.state = 'backoff';
  const row = call('GET').instances[0];
  assert.equal(row.requested, true); assert.equal(row.canEdit, false);
  assert.throws(() => call('PUT', [id], { name: 'Unsafe' }), { status: 409 });
  assert.throws(() => call('POST', [id, 'jar'], {}, Buffer.from('PK Main-Class: Test')), { status: 409 });
});

test('game status distinguishes readiness from process state and fails closed for stale or missing readiness', () => {
  const { context } = load();
  const status = (state, readiness) => {
    context.instance = { state, readiness };
    return vm.runInContext('gsStatus(instance)', context);
  };
  assert.equal(status('starting', 'inactive'), 'Starting');
  assert.equal(status('running', 'starting'), 'Starting');
  assert.equal(status('running', 'ready'), 'Ready (server-reported)');
  assert.equal(status('running', 'stopping'), 'Stopping');
  assert.equal(status('running', undefined), 'Running — readiness unconfirmed');
  assert.equal(status('running', 'new-format'), 'Running — readiness unconfirmed');
  assert.equal(status('backoff', 'ready'), 'Restarting after a crash');
  assert.equal(status('stopped', 'ready'), 'Stopped');
  assert.equal(status('unknown-process-state', 'ready'), 'Readiness unconfirmed');
  assert.match(html, /Server-reported readiness does not verify network access or plugin health\./);
});
test('readiness never enables file changes on a live process', () => {
  const { context } = load();
  context.data = { instances: [{ id: 'mc-a', name: 'A', state: 'running', readiness: 'ready', requested: true,
    canEdit: false, software: 'paper', port: 25566, java: 21, memoryMb: 1024, hasJar: true, javaReady: true, acceptEula: true }] };
  const card = vm.runInContext('gsCards(data)', context);
  assert.match(card, /Ready \(server-reported\)/);
  assert.match(card, /data-gs-jar="mc-a"[^>]*disabled/);
  assert.match(card, /data-act="gsEdit"[^>]*disabled/);
  assert.match(card, /data-op="start"[^>]*disabled/);
});
test('mock readiness belongs to the new attempt, not queued or previous ready callbacks', () => {
  const { id, instance, call, jobs } = mockGame();
  call('POST', [id, 'start']); jobs.shift()();
  assert.equal(call('GET').instances[0].readiness, 'starting');
  const oldReady = jobs.shift();
  call('POST', [id, 'restart']); jobs.shift()();
  oldReady();
  assert.equal(call('GET').instances[0].readiness, 'starting');
  jobs.shift()();
  assert.equal(call('GET').instances[0].readiness, 'ready');
  assert.equal(instance.state, 'running');
  call('POST', [id, 'console'], { command: 'stop' });
  assert.equal(call('GET').instances[0].readiness, 'inactive');
  instance.state = 'backoff'; instance.readiness = 'ready';
  assert.equal(call('GET').instances[0].readiness, 'inactive');
});

test('scoped operation renderer escapes errors and offers cancellation only while queued', () => {
  const { context } = load();
  context.op = {id: 'op-a', kind: 'start', state: 'queued', cancellable: true, error: '<img onerror=bad()>'};
  let output = vm.runInContext('gsOperation(op)', context);
  assert.match(output, /Operation queued/); assert.match(output, /data-act="gsCancel"/);
  assert.match(output, /&lt;img/); assert.doesNotMatch(output, /<img/);
  for (const state of ['running', 'cancelling', 'failed', 'cancelled', 'succeeded']) {
    context.op.state = state;
    output = vm.runInContext('gsOperation(op)', context);
    assert.doesNotMatch(output, /data-act="gsCancel"/);
  }
});
test('mock queued cancellation acknowledges without starting or adding unbounded pending jobs', () => {
  const { id, instance, call, jobs } = mockGame();
  const queued = call('POST', [id, 'start']);
  assert.equal(call('POST', ['operations', queued.operation.id, 'cancel']).operation.state, 'cancelling');
  assert.throws(() => call('POST', [id, 'restart']), {status: 409});
  jobs.shift()();
  const data = call('GET');
  assert.equal(data.pending, null); assert.equal(data.operation.state, 'cancelled');
  assert.equal(instance.state, 'stopped'); assert.equal(jobs.length, 0);
  assert.throws(() => call('POST', ['operations', queued.operation.id, 'cancel']), {status: 409});
});
test('mock per-instance failure survives later unrelated runtime work', () => {
  const { id, instance, call, jobs } = mockGame();
  instance.acceptEula = false;
  call('POST', [id, 'start']); jobs.shift()();
  assert.equal(call('GET').instances[0].operation.state, 'failed');
  call('POST', ['runtime'], {java: 17}); jobs.shift()();
  const data = call('GET');
  assert.equal(data.operation.kind, 'runtime'); assert.equal(data.operation.state, 'succeeded');
  assert.equal(data.instances[0].operation.state, 'failed');
  assert.match(data.instances[0].operation.error, /EULA/);
});
test('cancel action uses the selected phone endpoint and recovers on rejection', async () => {
  const calls = [], errors = [];
  const {actions} = load({api: async (...args) => { calls.push(args); throw new Error('Already running'); }, toast: e => errors.push(e)});
  const button = {dataset: {operation: 'op-a'}, disabled: false};
  await actions.gsCancel(button);
  assert.equal(calls[0][0], 'game-servers/operations/op-a/cancel'); assert.equal(calls[0][1].method, 'POST');
  assert.equal(button.disabled, false); assert.deepEqual(errors, ['Already running']);
});

test('game lifecycle jobs are bound to their admitting service and stale releases are identity guarded', () => {
  const backend = fs.readFileSync('app/src/main/java/dev/homedroid/GameServers.kt', 'utf8');
  const service = fs.readFileSync('app/src/main/java/dev/homedroid/ServerService.kt', 'utf8');
  assert.match(backend, /pendingOperationId == id/);
  assert.match(backend, /operations.abandonQueued/);
  assert.match(backend, /ServerService.gameSession\(\) === owner/);
  assert.match(service, /current !== service \|\| service.stopping/);
  assert.match(backend, /if \(began\) Jobs.finish/);
});

test('instance detail routes accept only generated IDs and known panels', () => {
  const {context} = load();
  const id = 'mc-' + 'a'.repeat(32);
  context.hash = `#game-servers/${id}/console`;
  assert.deepEqual(JSON.parse(JSON.stringify(vm.runInContext('gsRoute(hash)', context))), {id, panel: 'console'});
  for (const hash of ['#other/' + id, '#game-servers/../console', '#game-servers/%2fetc%2fpasswd', '#game-servers/%zz', '#game-servers/mc-a']) {
    context.hash = hash; assert.equal(vm.runInContext('gsRoute(hash).id', context), '');
  }
  context.hash = `#game-servers/${id}/unknown`;
  assert.equal(vm.runInContext('gsRoute(hash).panel', context), 'overview');
});
test('details and console actions create reloadable links without changing the selected phone', () => {
  const {context, actions} = load(); const id = 'mc-' + 'b'.repeat(32);
  actions.gsDetails({dataset: {id}}); assert.equal(context.location.hash, `#game-servers/${id}/overview`);
  actions.gsSelect({dataset: {id}}); assert.equal(context.location.hash, `#game-servers/${id}/console`);
  assert.equal(context.node, null);
  actions.gsDetails({dataset: {id: '../bad'}}); assert.equal(context.location.hash, `#game-servers/${id}/console`);
});
test('read-only overview escapes instance values and uses actual settings rather than defaults', () => {
  const {context} = load();
  context.i = {id: 'mc-a', port: 25567, software: '<unsafe>', java: 17, memoryMb: 768, autoStart: true, restartOnCrash: false, acceptEula: true, hasJar: true, javaReady: false};
  const output = vm.runInContext("gsOverview(i, 'phone.test')", context);
  assert.match(output, /phone.test:25567/); assert.match(output, /768/); assert.match(output, /&lt;unsafe/);
  assert.doesNotMatch(output, /<unsafe>/); assert.match(output, /Start with Homedroid/); assert.match(output, /Yes/); assert.match(output, /No/);
});
function detailFixture(apiOverride) {
  const elements = new Map();
  const element = s => {
    if (!elements.has(s)) elements.set(s, {value: '', textContent: '', innerHTML: '', addEventListener() {}, classList: {toggle() {}}, setAttribute() {}});
    return elements.get(s);
  };
  const a = {id: 'mc-' + 'a'.repeat(32), name: 'A', state: 'running', readiness: 'ready', canEdit: false};
  const b = {...a, id: 'mc-' + 'b'.repeat(32), name: 'B'};
  const calls = [], location = {hash: `#game-servers/${a.id}/console`};
  const fixture = load({$: element, location, history: {replaceState: (_a, _b, value) => { location.hash = value; }},
    setHTML: (e, value) => { e.innerHTML = value; }, refresh() {}, toast() {},
    api: async route => { calls.push(route); return apiOverride ? apiOverride(route, [a,b]) : route === 'game-servers' ? {instances: [a,b]} : {lines: []}; }});
  return {...fixture, a, b, element, calls};
}
test('polling preserves a console draft but switching instance or phone clears selection safely', async () => {
  const f = detailFixture();
  await vm.runInContext('renderGameServers()', f.context);
  f.element('#gsCommand').value = 'say unsent';
  await vm.runInContext('renderGameServers()', f.context);
  assert.equal(f.element('#gsCommand').value, 'say unsent');
  f.context.location.hash = `#game-servers/${f.b.id}/overview`;
  await vm.runInContext('renderGameServers()', f.context);
  assert.equal(f.element('#gsCommand').value, ''); assert.equal(f.element('#gsDetailName').textContent, 'B');
  assert.equal(f.calls.includes(`game-servers/${f.b.id}/console`), false);
  f.context.node = 'another-phone'; await vm.runInContext('renderGameServers()', f.context);
  assert.equal(f.context.location.hash, '#game-servers'); assert.equal(vm.runInContext('gs.selected', f.context), '');
});
test('late console responses cannot update a different detail route', async () => {
  let release;
  const f = detailFixture((route, instances) => route === 'game-servers' ? {instances} : new Promise(resolve => { release = resolve; }));
  const render = vm.runInContext('renderGameServers()', f.context);
  await new Promise(resolve => setImmediate(resolve));
  f.context.location.hash = `#game-servers/${f.b.id}/console`;
  release({lines: ['private to A']}); await render;
  assert.equal(f.element('#gsConsole').textContent, '');
});

test('late command completion cannot clear an identical new draft after navigation', async () => {
  const f = detailFixture(); await vm.runInContext('renderGameServers()', f.context);
  let complete;
  f.context.api = async () => new Promise(resolve => { complete = resolve; });
  const input = f.element('#gsCommand'); input.value = 'say same text';
  const submitted = f.element('#gsCommandForm').onsubmit({preventDefault() {}});
  f.context.location.hash = `#game-servers/${f.b.id}/console`;
  complete({ok: true}); await submitted;
  assert.equal(input.value, 'say same text');
});

test('catalogues are explicit and polled status never performs provider I/O', () => {
  const backend = fs.readFileSync('app/src/main/java/dev/homedroid/GameServers.kt', 'utf8');
  const status = backend.slice(backend.indexOf('seg.isEmpty() && r.method == "GET"'), backend.indexOf('seg.size == 3 && seg[0] == "operations"'));
  assert.doesNotMatch(status, /GameCatalog|connection\(|URL\(|alpine\.run/);
  assert.match(backend, /GameInstallCore\.firstInstall/);
  assert.match(backend, /artifact\.checksum == expected/);
  assert.match(backend, /GameInstallCore\.clearMetadata\(dir\)/);
  assert.match(backend, /GameCatalogCore\.compatible\(next\.java/);
  const provider = fs.readFileSync('app/src/main/java/dev/homedroid/GameCatalog.kt', 'utf8');
  assert.match(provider, /instanceFollowRedirects = false/);
  assert.match(provider, /readTimeout = 15_000/);
  assert.match(provider, /MAX_JSON/);
  assert.doesNotMatch(provider, /schedule|Thread\(|Timer\(/);
});
test('setup has real steps, explicit provider loading, localized review and stale-request guards', () => {
  assert.match(source, /data-gs-step="0"/); assert.match(source, /data-gs-step="1"/); assert.match(source, /data-gs-step="2"/);
  assert.match(source, /target === node && dlg\.open/);
  assert.match(source, /request !== state\.request/);
  assert.match(source, /body:\{version: state\.artifact\.version, checksum: state\.artifact\.checksum,/);
  assert.match(source, /created = await api\('game-servers'/);
  assert.doesNotMatch(source.slice(source.indexOf('function gsSetup'), source.indexOf('async function gsEdit')), /acceptEula.*checked = true/);
  assert.match(source, /data\.operation\?\.instanceId === route\.id/);
});
test('mock verified installation is scoped, persists provenance and never requests a start', () => {
  const f = mockGame(); f.instance.hasJar = false; f.instance.requested = false;
  const release = f.call('GET', ['catalog', 'paper', '1.21.4']);
  assert.equal(release.algorithm, 'SHA-256');
  const result = f.call('POST', [f.id, 'install'], {version: release.version, checksum: release.checksum});
  assert.equal(result.operation.kind, 'install'); assert.equal(result.operation.instanceId, f.id);
  assert.throws(() => f.call('PUT', [f.id], {memoryMb: 2048}), /queued or running/);
  f.jobs.shift()();
  const installed = f.call('GET').instances[0];
  assert.equal(installed.hasJar, true); assert.equal(installed.installed.version, release.version);
  assert.equal(installed.requested, false); assert.equal(installed.state, 'stopped');
  assert.equal(installed.operation.state, 'succeeded'); assert.equal(installed.operation.bytes, 100);
  assert.throws(() => f.call('POST', [f.id, 'install'], {version:release.version,checksum:release.checksum}), /empty instance/);
  assert.throws(() => f.call('PUT', [f.id], {java:17}), /below/);
  assert.throws(() => f.call('PUT', [f.id], {software:'vanilla'}), /software cannot change/);
});
test('mock install checksum mismatch, Java mismatch and queued cancellation activate nothing', () => {
  for (const mode of ['checksum','java','cancel']) {
    const f = mockGame(); f.instance.hasJar = false; f.instance.requested = false;
    if (mode === 'java') f.instance.java = 17;
    const release = f.call('GET', ['catalog','paper','1.21.4']);
    const result = f.call('POST', [f.id,'install'], {version: release.version, checksum: mode === 'checksum' ? 'b'.repeat(64) : release.checksum});
    if (mode === 'cancel') f.call('POST', ['operations',result.operation.id,'cancel']);
    f.jobs.shift()();
    const row = f.call('GET').instances[0];
    assert.equal(row.hasJar,false); assert.equal(row.requested,false);
    assert.equal(row.operation.state, mode === 'cancel' ? 'cancelled' : 'failed');
  }
});
test('mock automatic installation refuses missing EULA and existing world data', () => {
  const f = mockGame(); f.instance.hasJar = false; f.instance.requested = false; f.instance.acceptEula = false;
  const a = f.call('GET', ['catalog','vanilla','1.21.4']); assert.equal(a.algorithm,'SHA-1');
  const body = {version:a.version,checksum:a.checksum};
  assert.throws(() => f.call('POST', [f.id,'install'], body), /EULA/);
  f.instance.acceptEula = true; f.instance.hasWorld = true;
  assert.throws(() => f.call('POST', [f.id,'install'], body), /empty instance/);
});

test('Fabric mock installation pins loader/installer as well as template digest', () => {
  for (const build of [undefined, '0.16.9/1.0.3', '0.16.10/1.0.3']) {
    const f = mockGame(); f.instance.hasJar = false; f.instance.software = 'fabric';
    const a = f.call('GET',['catalog','fabric','1.21.4']);
    f.call('POST',[f.id,'install'],{version:a.version,checksum:a.checksum,...(build ? {build} : {})});
    f.jobs.shift()();
    const row = f.call('GET').instances[0];
    assert.equal(row.hasJar, build === a.build);
    assert.equal(row.requested,false);
    if (row.hasJar) { assert.equal(row.installed.recipe,'fabric-unattended-v1'); assert.equal(row.installed.loader,'0.16.10'); }
  }
  const backend = fs.readFileSync('app/src/main/java/dev/homedroid/GameServers.kt','utf8');
  assert.match(backend,/body\.opt\("build"\) == artifact\.build/);
  assert.match(source, /state\.artifact\.software === 'fabric' \? \{build: state\.artifact\.build\}/);
  assert.match(source, /dependencies are downloaded by Fabric on first start/);
});
test('content mock uploads disabled jars, isolates instances and pins mutations to revisions', () => {
  const f = mockGame(); f.instance.software = 'fabric';
  const raw = Buffer.from('PK\x03\x04\n' + JSON.stringify({id:'example',name:'Example',version:'1',kind:'fabric',environment:'server',depends:{minecraft:'1.21.4'}}));
  const upload = () => f.call('POST',[f.id,'content'],{},raw,{name:'Example.jar'});
  const row = upload(); assert.equal(row.enabled,false); assert.equal(row.file,'Example.jar.disabled');
  assert.throws(upload,/already installed/);
  assert.throws(()=>f.call('PUT',[f.id,'content'],{file:row.file,sha256:'0'.repeat(64),action:'enable'}),/changed/);
  f.call('PUT',[f.id,'content'],{file:row.file,sha256:row.sha256,action:'enable'});
  let list = f.call('GET',[f.id,'content']).items; assert.equal(list[0].enabled,true);
  list[0].file = 'fake'; assert.equal(f.call('GET',[f.id,'content']).items[0].file,'Example.jar');
  f.instance.state = 'running'; f.instance.requested = true;
  assert.throws(()=>f.call('PUT',[f.id,'content'],{file:'Example.jar',sha256:row.sha256,action:'delete'}),/Stop/);
  f.instance.state = 'stopped';
  f.call('PUT',[f.id,'content'],{file:'Example.jar',sha256:row.sha256,action:'disable'});
  f.call('PUT',[f.id,'content'],{file:row.file,sha256:row.sha256,action:'delete'});
  assert.deepEqual(f.call('GET',[f.id,'content']).items,[]);
  const second = f.call('POST',[],{name:'Second',software:'fabric',port:25567});
  upload(); assert.deepEqual(f.call('GET',[second.id,'content']).items,[]);
  f.instance.software = 'vanilla'; assert.throws(()=>f.call('GET',[f.id,'content']),/does not support/);
});
test('content UI escapes metadata, disables mutations on running servers and leaves dependencies as data', () => {
  const {context,elements} = load({setHTML:(el,html)=>el.html=html});
  vm.runInContext(`gs.selected='mc-a'; gs.panel='content'; gs.content={id:'mc-a',target:null,items:[{file:'Example.jar.disabled',sha256:'a'.repeat(64),enabled:false,metadata:{name:'<img onerror=bad()>',version:'<script>',depends:{minecraft:'<svg onload=bad()>'}}}]}; gsRenderContent({id:'mc-a',software:'fabric',hasJar:true,canEdit:false});`,context);
  const markup = elements.get('#gsContentList').html;
  assert.doesNotMatch(markup,/<img|<script|<svg/); assert.match(markup,/&lt;img/); assert.match(markup,/translate="no"/);
  assert.match(markup,/data-op="enable"[^>]*disabled/); assert.match(markup,/data-op="delete"[^>]*disabled/);
  assert.equal(elements.get('#gsContentUpload').disabled,true);
  vm.runInContext(`gsRenderContent({id:'mc-a',software:'fabric',hasJar:true,canEdit:true});`,context);
  assert.equal(elements.get('#gsContentUpload').disabled,false);
  assert.doesNotMatch(elements.get('#gsContentList').html,/data-op="enable"[^>]*disabled/);
});
test('content data requests are explicit, cached away from status and late results cannot repaint another instance', async () => {
  let resolve, requests=0;
  const {context,elements} = load({setHTML:(el,html)=>el.html=html,api:()=>{ requests++; return new Promise(r=>{resolve=r;}); }});
  vm.runInContext(`gs.selected='mc-a';gs.panel='content';location.hash='#game-servers/mc-a/content';gs.instances=[{id:'mc-a',software:'fabric',canEdit:true}];`,context);
  const task = vm.runInContext('gsLoadContent()',context);
  assert.equal(requests,1);
  vm.runInContext(`gs.selected='mc-b';gs.content=null;location.hash='#game-servers/mc-b/content';`,context);
  resolve({items:[{file:'must-not-render.jar'}]}); await task;
  assert.doesNotMatch(elements.get('#gsContentList').html,/must-not-render/);
  const backend = fs.readFileSync('app/src/main/java/dev/homedroid/GameServers.kt','utf8');
  const status = backend.slice(backend.indexOf('seg.isEmpty() && r.method == "GET"'), backend.indexOf('seg.size == 3 && seg[0] == "operations"'));
  assert.doesNotMatch(status,/contentStore|\.list\(|sha256|inspect/);
  assert.match(backend,/fileTarget = id/); assert.match(backend,/it\.id != fileTarget/);
  assert.match(backend,/contents\.mutate\(filename, body\.getString\("sha256"\), body\.getString\("action"\), commit\)/);
});

test('content action/state labels and game controls have explicit five-locale catalogue rows', () => {
  const rows = html.slice(html.indexOf('const DASH_ROWS = ['), html.indexOf('// ---- End dashboard copy'));
  for (const key of ['Enabled','Disabled','Enable','Disable','Console','Start','Stop']) {
    assert.ok(rows.includes(JSON.stringify(key)+','),key);
  }
  assert.match(source, /<pre translate="no" dir="ltr"/);
});
