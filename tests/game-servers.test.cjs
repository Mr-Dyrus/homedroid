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
    `gsCards({instances: [{id:'mc-a', name:'<img src=x onerror=bad()>', software:'paper', port:25566, memoryMb:1024, java:21, state:'stopped', requested:false, acceptEula:false, hasJar:false, javaReady:false}]})`,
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
    `gsCards({pending:'upload',instances:[{id:'mc-a',name:'A',software:'paper',port:25566,memoryMb:1024,java:21,state:'stopped',requested:false,acceptEula:true,hasJar:true,javaReady:true}]})`,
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
