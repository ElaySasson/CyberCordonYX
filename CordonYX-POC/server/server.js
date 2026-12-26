//commit check
// Signaling server: only introduces the two phones to each other.
// The video itself goes directly between the phones and never passes through here.
const http = require('http');
const os = require('os');
const { WebSocketServer, WebSocket } = require('ws');

const RELAYED = new Set(['offer', 'answer', 'ice']);
const HEARTBEAT_MS = 5000;

function createSignalingServer() {
  // code -> { sharer: socket | undefined, viewer: socket | undefined }
  const rooms = new Map();

  // Plain HTTP page, so a phone's browser can test whether it reaches this computer.
  const server = http.createServer((req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('CordonYX signaling server is running\n');
  });
  const wss = new WebSocketServer({ server, maxPayload: 256 * 1024 });

  const send = (ws, message) => {
    if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(message));
  };
  const otherRole = (role) => (role === 'sharer' ? 'viewer' : 'sharer');
  const refuse = (ws, reason) => {
    send(ws, { type: 'refused', reason });
    ws.close();
  };

  function join(ws, { code, role }) {
    if (!/^\d{6}$/.test(code) || (role !== 'sharer' && role !== 'viewer')) {
      return refuse(ws, 'bad-request');
    }
    const room = rooms.get(code) || {};
    if (role === 'viewer' && !room.sharer) return refuse(ws, 'no-session');
    if (room[role]) return refuse(ws, role === 'viewer' ? 'room-full' : 'code-in-use');

    room[role] = ws;
    rooms.set(code, room);
    ws.code = code;
    ws.role = role;
    console.log(`${role} joined`);
    send(ws, { type: 'joined' });

    const other = room[otherRole(role)];
    if (other) {
      send(ws, { type: 'peer-joined' });
      send(other, { type: 'peer-joined' });
    }
  }

  function leave(ws) {
    const room = rooms.get(ws.code);
    if (!room || room[ws.role] !== ws) return;
    delete room[ws.role];
    console.log(`${ws.role} left`);
    const other = room[otherRole(ws.role)];
    if (other) send(other, { type: 'peer-left' });
    else rooms.delete(ws.code);
  }

  wss.on('connection', (ws) => {
    ws.alive = true;
    ws.on('pong', () => { ws.alive = true; });
    ws.on('error', () => {}); // 'close' follows and cleans up
    ws.on('close', () => leave(ws));
    ws.on('message', (data) => {
      let message;
      try {
        message = JSON.parse(data);
      } catch {
        return;
      }
      if (!message || typeof message !== 'object') return;
      if (message.type === 'join' && !ws.role) return join(ws, message);
      if (ws.role && RELAYED.has(message.type)) {
        const room = rooms.get(ws.code);
        send(room && room[otherRole(ws.role)], message);
      }
    });
  });

  // Remove phones that disappeared without saying goodbye (Wi-Fi lost, app killed).
  const heartbeat = setInterval(() => {
    for (const ws of wss.clients) {
      if (!ws.alive) {
        ws.terminate();
        continue;
      }
      ws.alive = false;
      ws.ping();
    }
  }, HEARTBEAT_MS);
  server.on('close', () => clearInterval(heartbeat));

  return { server, wss };
}

if (require.main === module) {
  const port = Number(process.env.PORT) || 8080;
  const { server } = createSignalingServer();
  server.on('error', (e) => {
    console.error(e.code === 'EADDRINUSE' ? `Port ${port} is already in use` : e.message);
    process.exit(1);
  });
  server.listen(port, '0.0.0.0', () => {
    console.log(`Signaling server is running on port ${port}. Addresses of this computer:`);
    for (const [name, list] of Object.entries(os.networkInterfaces())) {
      for (const a of list) {
        if (a.family === 'IPv4' && !a.internal) console.log(`  ${a.address}   (${name})`);
      }
    }
    console.log('Enter the Wi-Fi address in the app on both phones.');
  });
}

module.exports = { createSignalingServer };
