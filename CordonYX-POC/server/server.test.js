const test = require('node:test');
const assert = require('node:assert');
const { once } = require('node:events');
const { WebSocket } = require('ws');
const { createSignalingServer } = require('./server');

async function withServer(run) {
  const { server, wss } = createSignalingServer();
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  const connect = async (code, role) => {
    const ws = new WebSocket(`ws://127.0.0.1:${server.address().port}`);
    const inbox = [];
    const waiting = [];
    ws.on('message', (d) => {
      const m = JSON.parse(d);
      if (waiting.length) waiting.shift()(m); else inbox.push(m);
    });
    ws.next = () => (inbox.length ? Promise.resolve(inbox.shift()) : new Promise((r) => waiting.push(r)));
    await once(ws, 'open');
    ws.send(JSON.stringify({ type: 'join', code, role }));
    return ws;
  };
  try {
    await run(connect);
  } finally {
    for (const c of wss.clients) c.terminate();
    server.close();
  }
}

test('introduces the phones and relays messages', () => withServer(async (connect) => {
  const a = await connect('123456', 'sharer');
  assert.equal((await a.next()).type, 'joined');
  const b = await connect('123456', 'viewer');
  assert.equal((await b.next()).type, 'joined');
  assert.equal((await b.next()).type, 'peer-joined');
  assert.equal((await a.next()).type, 'peer-joined');
  a.send(JSON.stringify({ type: 'offer', sdp: 'x' }));
  assert.deepEqual(await b.next(), { type: 'offer', sdp: 'x' });
  b.send(JSON.stringify({ type: 'answer', sdp: 'y' }));
  assert.deepEqual(await a.next(), { type: 'answer', sdp: 'y' });
}));

test('refuses a wrong code and a second viewer', () => withServer(async (connect) => {
  const a = await connect('111111', 'sharer');
  await a.next();
  assert.equal((await (await connect('222222', 'viewer')).next()).reason, 'no-session');
  await (await connect('111111', 'viewer')).next();
  assert.equal((await (await connect('111111', 'viewer')).next()).reason, 'room-full');
}));

test('viewer stays and is reconnected when the sharer comes back', () => withServer(async (connect) => {
  const a = await connect('333333', 'sharer');
  await a.next();
  const b = await connect('333333', 'viewer');
  await b.next();
  await b.next();
  a.close();
  assert.equal((await b.next()).type, 'peer-left');
  await connect('333333', 'sharer');
  assert.equal((await b.next()).type, 'peer-joined');
}));

test('ignores garbage', () => withServer(async (connect) => {
  const a = await connect('444444', 'sharer');
  await a.next();
  a.send('not json');
  a.send('null');
  a.send(JSON.stringify({ type: 'offer' })); // nobody there yet
  const b = await connect('444444', 'viewer');
  assert.equal((await b.next()).type, 'joined');
}));
