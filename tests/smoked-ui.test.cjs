'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const read = path => fs.readFileSync(path, 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const script = html.split('<script>')[1].split('</script>')[0];
const layout = script.slice(script.indexOf('// ---- Layout'), script.indexOf('// ---- end Layout'));
const ctx = vm.createContext({URL, console});
vm.runInContext(layout + '\nthis.prefs = {defaultPrefs, migratePrefs, resolveSkin, contrast};', ctx);

function firstPaint(raw, legacy, dark = false, unavailable = false) {
  const document = {documentElement: {dataset: {skin: 'homedroid-dark'}}};
  vm.runInNewContext(html.match(/<script data-theme-init>([\s\S]*?)<\/script>/)[1], {
    document, matchMedia: () => ({matches: dark}),
    localStorage: {getItem(key) { if (unavailable) throw Error('storage blocked'); return key === 'hd.prefs' ? raw : legacy; }},
  });
  return document.documentElement.dataset.skin;
}

test('smoked dark is the default, including first paint on a light-system device or blocked storage', () => {
  const p = ctx.prefs.defaultPrefs();
  assert.equal(p.theme.mode, 'fixed');
  assert.equal(p.theme.skin, 'homedroid-dark');
  assert.equal(ctx.prefs.resolveSkin(p, false), 'homedroid-dark');
  assert.equal(firstPaint(null, null, false), 'homedroid-dark');
  assert.equal(firstPaint(null, null, true), 'homedroid-dark');
  assert.equal(firstPaint(null, null, false, true), 'homedroid-dark');
  assert.equal(firstPaint('{bad json', null), 'homedroid-dark');
  assert.match(html, /<html[^>]+data-skin="homedroid-dark"/);
});

test('saved fixed, system, and legacy appearance choices agree before and after hydration', () => {
  for (const dark of [false, true]) for (const raw of [
    {v: 1, theme: {mode: 'system', light: 'paper', dark: 'midnight'}},
    {v: 1, theme: {mode: 'fixed', skin: 'oled'}},
    {v: 1, theme: {mode: 'fixed', skin: 'homedroid-light'}},
  ]) {
    assert.equal(firstPaint(JSON.stringify(raw), null, dark), ctx.prefs.resolveSkin(ctx.prefs.migratePrefs(raw), dark));
  }
  for (const legacy of ['light', 'dark', 'auto']) for (const dark of [false, true]) {
    assert.equal(firstPaint(null, legacy, dark), ctx.prefs.resolveSkin(ctx.prefs.migratePrefs(null, legacy), dark));
  }
});

test('native curated smoke palettes maintain readable text and semantic foregrounds', () => {
  const source = read('app/src/main/java/dev/homedroid/UiTokens.kt');
  for (const name of ['Dark', 'Light']) {
    const block = source.split(`private fun curated${name}() = Palette(`)[1].split('\n        )')[0];
    const colors = Object.fromEntries([...block.matchAll(/(\w+) = c\("(#[a-fA-F0-9]{6})"\)/g)].map(m => [m[1], m[2]]));
    for (const background of ['background', 'surfaceLowest', 'surfaceLow', 'surfaceContainer', 'surfaceHigh', 'surfaceHighest']) {
      for (const foreground of ['onSurface', 'onSurfaceVariant']) {
        assert.ok(ctx.prefs.contrast(colors[foreground], colors[background]) >= 4.5, `${name} ${foreground}/${background}`);
      }
    }
    for (const role of ['Primary', 'SecondaryContainer', 'TertiaryContainer', 'Error', 'ErrorContainer', 'SuccessContainer', 'WarningContainer']) {
      const background = role[0].toLowerCase() + role.slice(1);
      assert.ok(ctx.prefs.contrast(colors['on' + role], colors[background]) >= 4.5, `${name} on${role}/${background}`);
    }
  }
});

test('smoked default uses shared primitives without a blur engine, frame loop, or external assets', () => {
  const smoke = read('app/src/main/java/dev/homedroid/SmokeDrawable.kt');
  const draw = smoke.split('override fun draw(canvas: Canvas)')[1].split('override fun setAlpha')[0];
  assert.doesNotMatch(draw, /\b(?:Paint|Path|RectF|Bitmap)\(/);
  assert.doesNotMatch(smoke, /import .*\b(?:Bitmap|RenderEffect|RenderScript|ValueAnimator|Handler|Choreographer)\b/);
  assert.match(smoke, /override fun onBoundsChange/);
  const material = html.split('/* ===== Smoked material system:')[1].split('/* ===== end Smoked material system')[0];
  assert.doesNotMatch(material, /(?:url\(|@import|radial-gradient|linear-gradient|animation:\s*[^\s][^;}]*infinite|backdrop-filter:\s*(?:blur|url))/);
  assert.match(read('app/src/main/java/dev/homedroid/Config.kt'), /getString\("appearance", "dark"\)/);
  assert.match(read('app/src/main/java/dev/homedroid/Config.kt'), /getBoolean\("dynamic_color", false\)/);
  assert.match(read('app/src/main/java/dev/homedroid/DockPrefs.kt'), /getString\("palette", "ember"\)/);
});

test('companion, share and app gate share the warm smoke palette without external styling dependencies', () => {
  for (const file of ['desktop/src/ui.html', 'app/src/main/assets/direct-share.html', 'app/src/main/java/dev/homedroid/AppGate.kt']) {
    const source = read(file);
    assert.match(source, /#0c0c0d/);
    assert.match(source, /#ffa45b/);
    assert.doesNotMatch(source, /<link[^>]+href="https?:\/\/|<script[^>]+src="https?:\/\//);
  }
});
