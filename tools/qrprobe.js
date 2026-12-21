// 探针：验证 SSO 扫码登录的 WebSocket 链路（register -> serverUID -> qrcode）
// 只做读取验证，不触发登录。
const https = require('https');
const tls = require('tls');
const crypto = require('crypto');

const HOST = 'jxut.educationgroup.cn';

function getAuthCode() {
  return new Promise((resolve, reject) => {
    https.get('https://' + HOST + '/sso/auth', {
      headers: { 'User-Agent': 'Mozilla/5.0 (Linux; Android 13) Mobile Safari/537.36' },
    }, (res) => {
      const sc = res.headers['set-cookie'] || [];
      let auth = '';
      for (const c of sc) {
        const m = /(^|;\s*)auth_code=([^;]+)/.exec(c);
        if (m) auth = m[2];
      }
      res.resume();
      auth ? resolve({ auth, cookies: sc }) : reject(new Error('no auth_code'));
    }).on('error', reject);
  });
}

function maskFrame(text) {
  const payload = Buffer.from(text, 'utf8');
  const mask = crypto.randomBytes(4);
  let header;
  if (payload.length < 126) {
    header = Buffer.from([0x81, 0x80 | payload.length]);
  } else {
    header = Buffer.alloc(4);
    header[0] = 0x81;
    header[1] = 0x80 | 126;
    header.writeUInt16BE(payload.length, 2);
  }
  const masked = Buffer.alloc(payload.length);
  for (let i = 0; i < payload.length; i++) masked[i] = payload[i] ^ mask[i % 4];
  return Buffer.concat([header, mask, masked]);
}

function encodeFrames(frames) {
  if (frames.length === 0) return Buffer.alloc(0);
  const out = [];
  for (const f of frames) {
    out.push(maskFrame(f));
  }
  return Buffer.concat(out);
}

(async () => {
  const { auth } = await getAuthCode();
  console.log('auth_code =', auth);

  const key = crypto.randomBytes(16).toString('base64');
  const sock = tls.connect({ host: HOST, port: 443, servername: HOST }, () => {
    sock.write(
      'GET /sso/qrAuth.ws HTTP/1.1\r\n' +
      'Host: ' + HOST + '\r\n' +
      'Upgrade: websocket\r\n' +
      'Connection: Upgrade\r\n' +
      'Sec-WebSocket-Key: ' + key + '\r\n' +
      'Sec-WebSocket-Version: 13\r\n' +
      'Origin: https://' + HOST + '\r\n' +
      'Cookie: auth_code=' + auth + '\r\n' +
      'User-Agent: Mozilla/5.0 (Linux; Android 13) Mobile Safari/537.36\r\n\r\n'
    );
  });

  let handshook = false;
  let buf = Buffer.alloc(0);

  sock.on('data', (d) => {
    buf = Buffer.concat([buf, d]);
    if (!handshook) {
      const idx = buf.indexOf('\r\n\r\n');
      if (idx < 0) return;
      const head = buf.slice(0, idx).toString();
      console.log('handshake ->', head.split('\r\n')[0]);
      if (!/101/.test(head)) {
        const ck = /set-cookie:([^\r\n]*)/i.exec(head);
        if (ck) console.log('set-cookie:', ck[1]);
        sock.end();
        process.exit(1);
      }
      handshook = true;
      buf = buf.slice(idx + 4);
      console.log('sending register...');
      sock.write(encodeFrames([JSON.stringify({ auth_code: auth, method: 'register' })]));
    }
    // 解析服务端帧（不 mask）
    while (buf.length >= 2) {
      const opcode = buf[0] & 0x0f;
      let len = buf[1] & 0x7f;
      let off = 2;
      if (len === 126) {
        if (buf.length < 4) return;
        len = buf.readUInt16BE(2);
        off = 4;
      } else if (len === 127) {
        if (buf.length < 10) return;
        len = Number(buf.readBigUInt64BE(2));
        off = 10;
      }
      if (buf.length < off + len) return;
      const payload = buf.slice(off, off + len);
      buf = buf.slice(off + len);

      if (opcode === 1) {
        const msg = payload.toString();
        console.log('frame <-', msg);
        try {
          const o = JSON.parse(msg);
          if (o.method === 'register' && o.serverUID) {
            console.log('serverUID =', o.serverUID);
            https.get('https://' + HOST + '/sso/qrAuth/qrcode?auth_code=' + auth +
              '&serverUID=' + o.serverUID + '&time=' + Date.now(),
              { headers: { Cookie: 'auth_code=' + auth } }, (r) => {
                console.log('qrcode ->', r.statusCode, r.headers['content-type']);
                const chunks = [];
                r.on('data', (c) => chunks.push(c));
                r.on('end', () => {
                  const b = Buffer.concat(chunks);
                  console.log('qrcode bytes =', b.length, 'png =', b.slice(1, 4).toString() === 'PNG');
                  require('fs').writeFileSync(__dirname + '/qr_live.png', b);
                  sock.destroy();
                  process.exit(0);
                });
              }).on('error', (e) => { console.log('qrcode err', e.message); process.exit(1); });
          }
        } catch (e) { /* ignore */ }
      } else if (opcode === 8) {
        console.log('server closed');
        process.exit(0);
      } else if (opcode === 9) {
        // ping -> pong
        sock.write(maskFrame(''));
      }
    }
  });

  sock.on('error', (e) => { console.log('sock err', e.message); process.exit(1); });
  setTimeout(() => { console.log('timeout'); process.exit(1); }, 20000);
})();
