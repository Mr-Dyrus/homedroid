// node --test tests/test-runner.test.cjs: the platform-aware runner in tools/test.mjs.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {pathToFileURL} = require('node:url');

// A file:// URL, since import() takes no C:\ paths on Windows.
const load = () => import(pathToFileURL(path.resolve('tools/test.mjs')).href);

test('arguments pick suites, and refuse unknown ones', async () => {
  const {parseArgs} = await load();
  assert.deepEqual(parseArgs([]).suites, ['node', 'jvm', 'desktop']);
  assert.deepEqual(parseArgs(['--suite', 'jvm', '--suite', 'node']).suites, ['jvm', 'node']);
  assert.equal(parseArgs(['--no-install']).install, false);
  assert.equal(parseArgs(['--list']).list, true);
  assert.throws(() => parseArgs(['--suite', 'python']), /unknown suite/);
  assert.throws(() => parseArgs(['--fast']), /unknown option/);
});

test('which finds commands with Windows extensions only on Windows', async () => {
  const {which} = await load();
  const files = new Set([path.join('C:\\tools', 'jq.exe'), path.join('/usr/bin', 'jq')]);
  const exists = p => files.has(p);
  assert.equal(which('jq', 'C:\\none;C:\\tools', 'win32', exists), path.join('C:\\tools', 'jq.exe'));
  assert.equal(which('jq', '/opt:/usr/bin', 'linux', exists), path.join('/usr/bin', 'jq'));
  assert.equal(which('jq', '/opt', 'linux', exists), null);
});

test('a pinned jq exists for every platform CI and contributors use, with a SHA-256 each', async () => {
  const {JQ} = await load();
  for (const key of ['linux-x64', 'linux-arm64', 'darwin-x64', 'darwin-arm64', 'win32-x64', 'win32-arm64']) {
    const [name, sha] = JQ.assets[key];
    assert.match(name, /^jq-(linux|macos|windows)-(amd64|arm64)(\.exe)?$/, key);
    assert.match(sha, /^[0-9a-f]{64}$/, key);
    assert.ok(JQ.url(name).startsWith(`https://github.com/jqlang/jq/releases/download/jq-${JQ.version}/`));
  }
  assert.equal(new Set(Object.values(JQ.assets).map(a => a[1])).size, 6, 'no copied hashes');
});

test('the runner checks the same shell tools the media-stack tests need', async () => {
  const {POSIX_TOOLS} = await load();
  const tests = fs.readFileSync('tests/media-stack.test.cjs', 'utf8');
  const listed = /const TOOLS = \[([^\]]+)\]/.exec(tests)[1].match(/'([a-z]+)'/g).map(s => s.slice(1, -1));
  assert.deepEqual([...POSIX_TOOLS].sort(), listed.sort());
});

test('downloaded tools stay out of git', () => {
  assert.match(fs.readFileSync('.gitignore', 'utf8'), /^\.tools\/$/m);
});

test('strict mode and explicitly requested suites cannot silently skip', async () => {
  const {parseArgs, resultCode} = await load();
  const skipped = [{suite: 'jvm', status: 'skipped', why: 'no JDK'}];
  assert.equal(resultCode(skipped, parseArgs([])), 0, 'automatic local detection stays permissive');
  assert.equal(resultCode(skipped, parseArgs(['--strict'])), 1);
  assert.equal(resultCode(skipped, parseArgs(['--require-all'])), 1);
  assert.equal(resultCode(skipped, parseArgs(['--suite', 'jvm'])), 1);
  assert.equal(resultCode([{suite: 'node', status: 'passed'}], parseArgs(['--suite', 'node'])), 0);
  assert.equal(resultCode([{suite: 'node', status: 'FAILED'}], parseArgs([])), 1);
});

test('PR and release validation share the complete dashboard suite; macOS runs before tags', () => {
  for (const name of ['build', 'release']) {
    assert.match(fs.readFileSync(`.github/workflows/${name}.yml`, 'utf8'), /uses: \.\/\.github\/actions\/dashboard-tests/);
  }
  assert.match(fs.readFileSync('.github/actions/dashboard-tests/action.yml', 'utf8'), /--suite node --strict --no-install/);
  const desktop = fs.readFileSync('.github/workflows/desktop.yml', 'utf8');
  assert.match(desktop.slice(desktop.indexOf('  check:'), desktop.indexOf('  check-windows:')), /os: \[ubuntu-latest, macos-latest\]/);
});
