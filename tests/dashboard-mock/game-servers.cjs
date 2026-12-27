'use strict';
// Synthetic native game-instance API. Never executes or persists uploaded code.
const crypto = require('node:crypto');
const ID = /^mc-[a-f0-9]{32}$/;
const fields = ['name', 'software', 'port', 'memoryMb', 'java', 'acceptEula', 'autoStart', 'restartOnCrash'];
function state(p) {
  return (p.gameServers ||= { instances: [], java: new Set(), logs: {}, pending: null });
}
function validate(body, id, state, fail) {
  if (!body || typeof body !== 'object' || Array.isArray(body) || Object.keys(body).some((k) => !fields.includes(k)))
    fail(400, 'Unknown game server setting');
  const v = {
    software: 'paper',
    port: 25565,
    memoryMb: 1024,
    java: 21,
    acceptEula: false,
    autoStart: false,
    restartOnCrash: false,
    ...body,
  };
  if (typeof v.name !== 'string' || !v.name.trim() || v.name.trim().length > 80 || /[\x00-\x1f\x7f-\x9f]/.test(v.name))
    fail(400, 'Invalid server name');
  v.name = v.name.trim();
  if (!['paper', 'vanilla', 'fabric'].includes(v.software)) fail(400, 'Unsupported server software');
  for (const [k, min, max] of [
    ['port', 1024, 65535],
    ['memoryMb', 256, 16384],
    ['java', 17, 25],
  ])
    if (!Number.isInteger(v[k]) || v[k] < min || v[k] > max) fail(400, `Invalid ${k}`);
  if (![17, 21, 25].includes(v.java)) fail(400, 'Choose Java 17, 21 or 25');
  if ([8800, 8022, 8080, 25565].includes(v.port) || state.instances.some((i) => i.id !== id && i.port === v.port))
    fail(400, 'Port is reserved or assigned to another server');
  for (const k of ['acceptEula', 'autoStart', 'restartOnCrash'])
    if (typeof v[k] !== 'boolean') fail(400, `Invalid ${k}`);
  return v;
}
function artifact(software, version = '1.21.4') {
  return {software, version, build: software === 'fabric' ? '0.16.10/1.0.3' : software === 'paper' ? '123' : version, java: 21, javaMinimum: 21,
    ...(software === 'fabric' ? {loader:'0.16.10',installer:'1.0.3'} : {}),
    algorithm: software !== 'vanilla' ? 'SHA-256' : 'SHA-1', checksum: 'a'.repeat(software !== 'vanilla' ? 64 : 40), size: 100};
}
function handle(p, method, seg, b, raw, query, fail, later) {
  const s = state(p),
    row = (i) => {
      // Simulate terminal intent cleanup, not actual process supervision.
      if (i.state === 'stopped' && s.lifecycleTarget !== i.id) i.requested = false;
      const operation = s.operation?.instanceId === i.id ? s.operation : (s.operations || []).find(o => o.instanceId === i.id);
      return { ...i, operation: operation || null, readiness: i.state === 'running' ? (i.readiness || 'unconfirmed') : 'inactive', canEdit: !i.requested && i.state === 'stopped', javaReady: s.java.has(i.java) };
    };
  const idle = () => {
    if (s.pending) fail(409, 'A game server operation is already queued or running');
  };
  const stopped = (i) => {
    if (i.requested || i.state !== 'stopped') fail(409, 'Stop this server first');
  };
  const remember = op => {
    s.operations = [op, ...(s.operations || [])].slice(0, 32);
    s.operation = null;
  };
  const queued = (title, fn, lifecycleId = null, java = null) => {
    idle();
    const op = {id: 'op-' + crypto.randomBytes(16).toString('hex'), kind: java ? 'runtime' : title.split(' ')[0], instanceId: lifecycleId, java, state: 'queued', cancellable: true, error: null};
    s.pending = title; s.lifecycleTarget = lifecycleId; s.operation = op;
    later(() => {
      if (op.state === 'cancelling') {
        op.state = 'cancelled'; remember(op); s.pending = null; s.lifecycleTarget = null; return;
      }
      op.state = 'running'; op.cancellable = false;
      try {
        fn(); s.error = null; op.state = 'succeeded';
      } catch (e) {
        s.error = op.error = e.message.slice(0, 2048); op.state = 'failed';
      } finally {
        s.pending = null; s.lifecycleTarget = null; remember(op);
      }
    }, 40);
    return { queued: true, operation: {...op} };
  };
  if (seg[0] === 'catalog' && method === 'GET') {
    if (!['paper', 'vanilla', 'fabric'].includes(seg[1])) fail(400, 'Unsupported server provider');
    if (seg.length === 2) return {software: seg[1], versions: ['1.21.4', '1.20.6', '1.18.2'], cacheSeconds: 600};
    if (seg.length === 3 && ['1.21.4', '1.20.6', '1.18.2'].includes(seg[2])) return artifact(seg[1], seg[2]);
    fail(502, 'No supported release');
  }
  if (seg.length === 3 && seg[0] === 'operations' && seg[2] === 'cancel' && method === 'POST') {
    if (!/^op-[a-f0-9]{32}$/.test(seg[1])) fail(400, 'Invalid game operation ID');
    const op = s.operation;
    if (!op || op.id !== seg[1] || op.state !== 'queued') fail(409, 'Only a queued operation can be cancelled');
    op.state = 'cancelling'; op.cancellable = false;
    return {operation: {...op}};
  }
  if (!seg.length) {
    if (method === 'GET')
      return {
        schema: 1,
        address: p.ips?.[0] || '192.168.1.50',
        instances: s.instances.map(row),
        pending: s.pending,
        operation: s.operation || s.operations?.[0] || null,
        job: { running: !!s.pending, title: s.pending || '', error: s.error || null },
      };
    if (method === 'POST') {
      idle();
      if (s.instances.length >= 32) fail(400, 'Too many game servers');
      const id = 'mc-' + crypto.randomBytes(16).toString('hex');
      const i = {
        id,
        game: 'minecraft',
        ...validate(b, id, s, fail),
        state: 'stopped',
        requested: false,
        hasJar: false,
      };
      s.instances.push(i);
      s.logs[id] = [];
      return row(i);
    }
  }
  if (seg.join('/') === 'runtime' && method === 'POST') {
    if (!Number.isInteger(b.java) || ![17, 21, 25].includes(b.java)) fail(400, 'Choose Java 17, 21 or 25');
    return queued('Install Java', () => s.java.add(b.java), null, b.java);
  }
  if (!ID.test(seg[0] || '')) fail(400, 'Invalid game server ID');
  const i = s.instances.find((i) => i.id === seg[0]);
  if (!i) fail(404, 'No such game server');
  if (seg.length === 1 && method === 'PUT') {
    idle();
    row(i);
    stopped(i);
    const settings = Object.fromEntries(fields.map((k) => [k, i[k]]));
    const next = validate({ ...settings, ...b }, i.id, s, fail);
    if (i.hasJar && next.software !== i.software) fail(400, 'Server software cannot change while a jar is installed');
    if (i.installed && next.java < i.installed.javaMinimum) fail(400, 'Selected Java is below the installed server requirement');
    Object.assign(i, next);
    return row(i);
  }
  if (seg.length === 1 && method === 'DELETE') {
    idle();
    row(i);
    stopped(i);
    if (query.get('confirm') !== i.id) fail(400, 'Confirm the instance ID');
    s.instances = s.instances.filter((x) => x !== i);
    if (s.attempts) delete s.attempts[i.id];
    s.operations = (s.operations || []).filter(op => op.instanceId !== i.id);
    return { ok: true };
  }
  if (seg.length === 2 && seg[1] === 'install' && method === 'POST') {
    idle(); row(i); stopped(i);
    if (i.hasJar || i.hasWorld) fail(400, 'Automatic installation requires an empty instance');
    if (!i.acceptEula) fail(400, 'Accept the Minecraft EULA first');
    if (!b || Object.keys(b).length < 2 || Object.keys(b).length > 3 || Object.keys(b).some(k=>!['version','checksum','build'].includes(k)) || !['1.21.4','1.20.6','1.18.2'].includes(b.version)) fail(400, 'Choose a release and checksum');
    return queued('install Minecraft server', () => {
      const a = artifact(i.software, b.version);
      if (a.checksum !== b.checksum || i.software === 'fabric' && b.build !== a.build) throw new Error('Provider build changed; refresh and review the release');
      if (i.java < a.javaMinimum) throw new Error('Select compatible Java first');
      s.operation.bytes = 100; s.operation.total = 100;
      i.installed = {schema: 1, ...a, ...(i.software === 'fabric' ? {recipe:'fabric-unattended-v1',jarSha256:'b'.repeat(64)} : {})}; i.hasJar = true;
    }, i.id);
  }
  if (seg.length === 2 && seg[1] === 'content') {
    if (!['paper','fabric'].includes(i.software)) fail(400, 'This server software does not support mods or plugins');
    const items = i.content ||= [];
    if (method === 'GET') return {items: structuredClone(items)};
    idle(); row(i); stopped(i);
    if (!i.hasJar) fail(400, 'Install the server before adding content');
    const name = method === 'POST' ? query.get('name') : b.file;
    if (typeof name !== 'string' || !/^[A-Za-z0-9][A-Za-z0-9._ +()\-]{0,110}\.jar(?:\.disabled)?$/.test(name) || name.includes('..')) fail(400, 'Use a simple .jar filename');
    if (method === 'POST') {
      // Explicit synthetic marker, NOT ZIP validation. Production ZIP/parser cases are JVM-tested.
      if (!raw?.length || raw.length > 64*1024*1024 || !raw.subarray(0,4).equals(Buffer.from('PK\x03\x04'))) fail(400, 'Upload a content jar');
      let metadata;
      try { metadata = JSON.parse(raw.toString().substring(raw.indexOf(10)+1)); } catch (_) { fail(400,'Invalid synthetic content marker'); }
      if (metadata.kind !== i.software || metadata.environment === 'client') fail(400,'Upload server-compatible content');
      if (name.endsWith('.disabled') || items.length >= 128 || items.some(x=>x.file.replace(/\.disabled$/,'').toLowerCase() === name.toLowerCase() || x.metadata.id === metadata.id)) fail(400,'Content already installed or limit reached');
      const item = {file:name+'.disabled',enabled:false,metadata,sha256:crypto.createHash('sha256').update(raw).digest('hex'),size:raw.length};
      items.push(item); return structuredClone(item);
    }
    if (method === 'PUT') {
      if (Object.keys(b).length !== 3 || !['enable','disable','delete'].includes(b.action)) fail(400,'Invalid content action');
      const item = items.find(x=>x.file === name);
      if (!item || item.sha256 !== b.sha256) fail(400,'Content changed; refresh before retrying');
      if (b.action === 'delete') i.content = items.filter(x=>x !== item);
      else {
        const enable = b.action === 'enable';
        if (item.enabled === enable) fail(400,'Content already has that state');
        item.file = enable ? name.replace(/\.disabled$/,'') : name+'.disabled'; item.enabled = enable;
      }
      return {ok:true};
    }
  }
  if (seg.length === 2 && seg[1] === 'jar' && method === 'POST') {
    idle();
    row(i);
    stopped(i);
    // The real backend checks ZipFile + a bounded manifest; this mock only recognizes a test marker.
    if (
      !raw ||
      raw.length < 2 ||
      raw.length > 256 * 1024 * 1024 ||
      raw.readUInt16LE(0) !== 0x4b50 ||
      !raw.includes(Buffer.from('Main-Class:'))
    )
      fail(400, 'Upload a runnable server jar with a Main-Class');
    i.hasJar = true; i.installed = null;
    return { ok: true };
  }
  if (seg.length === 2 && seg[1] === 'console') {
    if (method === 'GET') return { lines: s.logs[i.id] };
    if (method === 'POST') {
      if (
        typeof b.command !== 'string' ||
        !b.command.trim() ||
        b.command.length > 2048 ||
        /[\x00-\x1f\x7f-\x9f]/.test(b.command)
      )
        fail(400, 'Invalid console command');
      if (i.state !== 'running') fail(409, 'The server console is not running');
      s.logs[i.id].push('> ' + b.command.replace(/^\//, ''));
      s.logs[i.id] = s.logs[i.id].slice(-200);
      if (b.command.replace(/^\//, '').trim() === 'stop') {
        i.state = 'stopped';
        i.readiness = 'inactive';
        row(i);
      }
      return { ok: true };
    }
  }
  if (seg.length === 2 && ['start', 'stop', 'restart'].includes(seg[1]) && method === 'POST')
    return queued(seg[1] + ' Minecraft server', () => {
      if (seg[1] !== 'stop' && (!i.acceptEula || !i.hasJar || !s.java.has(i.java)))
        throw new Error('Accept the EULA, upload a jar and install Java first');
      i.requested = seg[1] !== 'stop';
      i.state = i.requested ? 'running' : 'stopped';
      i.readiness = i.requested ? 'starting' : 'inactive';
      const attempt = (s.attempts ||= {})[i.id] = (s.attempts[i.id] || 0) + 1;
      if (i.requested) later(() => {
        if (s.attempts[i.id] !== attempt || i.state !== 'running' || i.readiness !== 'starting' || !s.instances.includes(i)) return;
        i.readiness = 'ready';
        s.logs[i.id].push('[12:00:00 INFO]: Done (0.500s)! For help, type "help"');
      }, 500);
      s.logs[i.id].push(
        i.requested ? 'Demo server process started (no real Minecraft process).' : 'Saving world; demo server stopped.',
      );
    }, i.id);
  fail(404, 'No such game server endpoint');
}
module.exports = { handle };
