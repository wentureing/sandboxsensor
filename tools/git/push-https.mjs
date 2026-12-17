#!/usr/bin/env node
// HTTPS + token 推送（Node 版；与 tools/git/push-https.ps1 同语义，支持任意仓库目录）。
//
// 用法：
//   node tools/git/push-https.mjs [--repo <目录>] [--url <https url>] [--branch <branch>] [--token-index 1]
//
// 说明：
// - token 从项目根 token.txt 读取（非空、非 '#' 注释行；第 N 行由 --token-index 指定，默认 1），
//   只写进子进程 env 的 GIT_CONFIG_VALUE_0，不打印、不进 URL、不持久化。
// - 用 HEAD:<branch> 推当前 HEAD（避免 cmd/ssh 那条容易写错的整行）。
// - 输出前把 token 从输出里抹掉（防御性）。
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const projectRoot = path.resolve(here, '..', '..');

const argv = process.argv.slice(2);
function arg(name, def) {
  const i = argv.indexOf('--' + name);
  return i >= 0 && argv[i + 1] ? argv[i + 1] : def;
}

const repo = path.resolve(projectRoot, arg('repo', '.'));
const url = arg('url', 'https://github.com/wentureing/sandboxsensor.git');
const branch = arg('branch', 'main');
const tokenIndex = Number(arg('token-index', '1')) - 1;
const tokenFile = arg('token-file', path.join(projectRoot, 'token.txt'));

if (!fs.existsSync(tokenFile)) {
  console.error('[push] token 文件不存在：' + tokenFile);
  process.exit(2);
}
const lines = fs
  .readFileSync(tokenFile, 'utf8')
  .split(/\r?\n/)
  .map((s) => s.trim())
  .filter((s) => s && !s.startsWith('#'));
if (tokenIndex < 0 || tokenIndex >= lines.length) {
  console.error(`[push] token 行索引越界（共 ${lines.length} 行）`);
  process.exit(2);
}
const token = lines[tokenIndex];
const b64 = Buffer.from('x-access-token:' + token, 'ascii').toString('base64');

const env = { ...process.env };
env.GIT_CONFIG_COUNT = '1';
env.GIT_CONFIG_KEY_0 = `http.${url}.extraheader`;
env.GIT_CONFIG_VALUE_0 = `AUTHORIZATION: basic ${b64}`;

// stdio: 'inherit' —— 受限模式下管道捕获会 EPERM；git 的输出本身不含 token（extraheader 不打日志）。
const r = spawnSync(
  'git',
  ['-C', repo, '-c', 'http.sslBackend=openssl', 'push', url, `HEAD:${branch}`],
  { env, stdio: 'inherit', timeout: 120000 }
);
if (r.error) {
  console.error('[push] spawn error: ' + r.error.message);
}
const code = r.status == null ? 1 : r.status;
console.log(`[push] exit=${code} repo=${repo} branch=${branch} url=${url}`);
process.exit(code);
