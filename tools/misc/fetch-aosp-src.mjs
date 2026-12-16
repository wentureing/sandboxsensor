// 抓 AOSP 源码（googlesource `?format=TEXT` 返回 base64）+ 解码落盘。
// 复用 tools/release/gh-api.mjs 的 CONNECT 代理模式（沙箱内 Schannel 不可用）。
// 用法: node tools/tmp/fetch-aosp-src.mjs <url-with-format-TEXT> <out.java>
import fs from 'node:fs';
import http from 'node:http';
import tls from 'node:tls';
import path from 'node:path';

const [ , , url, out ] = process.argv;
if (!url || !out) {
  console.error('用法: node tools/tmp/fetch-aosp-src.mjs <url> <out-file>');
  process.exit(2);
}
const PROXY = {
  host: process.env.GH_PROXY_HOST || '127.0.0.1',
  port: Number(process.env.GH_PROXY_PORT || 12450),
};

function fetchViaProxy(u) {
  return new Promise((resolve, reject) => {
    const target = new URL(u);
    const connectReq = http.request({
      host: PROXY.host, port: PROXY.port, method: 'CONNECT',
      path: `${target.host}:443`, timeout: 20000,
    });
    connectReq.on('connect', (res, socket) => {
      if (res.statusCode !== 200) { socket.destroy(); return reject(new Error(`CONNECT ${res.statusCode}`)); }
      const s = tls.connect({ socket, servername: target.host }, () => {
        s.write(
          `GET ${target.pathname}${target.search} HTTP/1.1\r\n` +
          `Host: ${target.host}\r\n` +
          `User-Agent: dsh-agent\r\n` +
          `Accept: */*\r\n` +
          `Connection: close\r\n\r\n`
        );
      });
      const chunks = [];
      s.on('data', (c) => chunks.push(c));
      s.on('end', () => {
        const buf = Buffer.concat(chunks);
        const idx = buf.indexOf('\r\n\r\n');
        if (idx < 0) return reject(new Error('no header end'));
        const head = buf.subarray(0, idx).toString('utf8');
        let body = buf.subarray(idx + 4);
        if (/transfer-encoding:\s*chunked/i.test(head)) {
          const parts = []; let pos = 0;
          while (pos < body.length) {
            const le = body.indexOf('\r\n', pos);
            if (le < 0) break;
            const size = parseInt(body.subarray(pos, le).toString('ascii').trim(), 16);
            if (!size || Number.isNaN(size)) break;
            const st = le + 2;
            parts.push(body.subarray(st, st + size));
            pos = st + size + 2;
          }
          body = Buffer.concat(parts);
        }
        const status = Number((head.match(/HTTP\/1\.\d (\d+)/) || [, '0'])[1]);
        resolve({ status, body });
      });
      s.on('error', reject);
      s.setTimeout(60000, () => { s.destroy(); reject(new Error('tls timeout')); });
    });
    connectReq.on('error', reject);
    connectReq.on('timeout', () => { connectReq.destroy(); reject(new Error('proxy timeout')); });
    connectReq.end();
  });
}

const r = await fetchViaProxy(url);
if (r.status !== 200) { console.error('HTTP', r.status); process.exit(1); }
const b64 = r.body.toString('utf8').replace(/\s+/g, '');
const text = Buffer.from(b64, 'base64').toString('utf8');
fs.mkdirSync(path.dirname(out), { recursive: true });
fs.writeFileSync(out, text);
console.log(`saved ${out} (${text.split('\n').length} 行, ${text.length} 字符)`);
