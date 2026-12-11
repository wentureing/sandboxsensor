#!/usr/bin/env node
// 变更耦合（change coupling）：哪些文件"总是一起改"。
//
// 为什么需要它：jscpd 看"代码长得像"，dup-funcs 看"函数体相同"，
// 但都看不到"职责耦合" —— 两个文件每次提交都一起动，说明它们之间有一条
// 隐性依赖（或一段胶水被反复同时修改）。本项目已出现：`VirtualEngine.kt`
// 与 `process/*.kt` 在 M3-2/M3-3 里 3 次同批修改。
//
// 判据：pair 的共现率 = co_commits / min(commits_A, commits_B)。
// 只看 git，不读代码 ⇒ 语言无关、零依赖、秒级。
//
// 用法：node tools/metrics/change-coupling.mjs --repo _ref/ShitJumpingVM [--top 15] [--min 3]
// 退出码：默认 0（report only）；--strict 时共现率 > 0.7 的 pair 视为失败。

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';

const argv = process.argv.slice(2);
const repoArg = argv.indexOf('--repo');
const repo = repoArg >= 0 ? argv[repoArg + 1] : '_ref/ShitJumpingVM';
const topArg = argv.indexOf('--top');
const top = topArg >= 0 ? parseInt(argv[topArg + 1], 10) : 15;
const minArg = argv.indexOf('--min');
const minCo = minArg >= 0 ? parseInt(argv[minArg + 1], 10) : 3;
const limitArg = argv.indexOf('--commits');
const commitLimit = limitArg >= 0 ? parseInt(argv[limitArg + 1], 10) : 400;
const logFileArg = argv.indexOf('--log-file');
const logFile = logFileArg >= 0 ? argv[logFileArg + 1] : null;
/** 默认排除 `src/test`：代码与其测试永远一起改，共现率 100% 是噪声。 */
const includeTests = argv.includes('--include-tests');
const strict = argv.includes('--strict');

let log;
if (logFile) {
  // 受限沙箱里 Node 子进程管道会 EPERM：由调用方先 `git log … > file`，这里只读文件。
  log = fs.readFileSync(logFile, 'utf8');
} else {
  try {
    log = execFileSync(
      'git',
      ['-C', repo, 'log', `--format=@@%H`, '--name-only', `-n`, String(commitLimit), '--', 'core', 'app', 'feature'],
      { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 },
    );
  } catch (e) {
    console.error(`git log 失败: ${e.message}`);
    console.error('受限环境可用：git -C <repo> log --format=@@%H --name-only -n 400 -- core app feature > log.txt');
    console.error('然后：node tools/metrics/change-coupling.mjs --log-file log.txt');
    process.exit(2);
  }
}

/** 解析成 [{sha, files:[...]}]，只保留 .kt。 */
const commits = [];
let cur = null;
for (const raw of log.split('\n')) {
  const line = raw.trim();
  if (!line) continue;
  if (line.startsWith('@@')) {
    cur = { sha: line.slice(2, 9), files: [] };
    commits.push(cur);
  } else if (cur && line.endsWith('.kt')) {
    // 默认排除测试：`X.kt` 与 `XTest.kt` 永远一起改（共现率 100%），是噪声
    if (!includeTests && line.includes('/src/test/')) continue;
    cur.files.push(line);
  }
}

const fileCommits = new Map();
const pairCount = new Map();
for (const c of commits) {
  const files = [...new Set(c.files)].sort();
  for (const f of files) fileCommits.set(f, (fileCommits.get(f) || 0) + 1);
  for (let i = 0; i < files.length; i++) {
    for (let j = i + 1; j < files.length; j++) {
      const key = `${files[i]}\u0000${files[j]}`;
      pairCount.set(key, (pairCount.get(key) || 0) + 1);
    }
  }
}

const pairs = [];
for (const [key, co] of pairCount) {
  if (co < minCo) continue;
  const [a, b] = key.split('\u0000');
  const ca = fileCommits.get(a) || 0;
  const cb = fileCommits.get(b) || 0;
  const ratio = co / Math.min(ca, cb);
  pairs.push({ a, b, co, ca, cb, ratio });
}
pairs.sort((x, y) => y.co - x.co || y.ratio - x.ratio);

console.log(`仓库: ${repo}`);
console.log(`提交样本: ${commits.length}（最近 ${commitLimit} 次，只算 .kt）`);
console.log(`文件: ${fileCommits.size} 个；共现 ≥${minCo} 次的 pair: ${pairs.length} 组\n`);

if (!pairs.length) {
  console.log('没有满足阈值的变更耦合（正常）。');
} else {
  console.log('共现  提交A 提交B  比率   文件对');
  for (const p of pairs.slice(0, top)) {
    const bar = p.ratio >= 0.7 ? ' ⚠' : '';
    console.log(
      `${String(p.co).padStart(4)}  ${String(p.ca).padStart(4)} ${String(p.cb).padStart(4)}  ` +
        `${(p.ratio * 100).toFixed(0).padStart(4)}%  ${p.a} ↔ ${p.b}${bar}`,
    );
  }
  const high = pairs.filter((p) => p.ratio >= 0.7);
  if (high.length) {
    console.log(
      `\n⚠ ${high.length} 组共现率 ≥70%：这些文件几乎总是一起改 ⇒ 职责可能耦合（或存在一段胶水被反复同改）。`,
    );
    console.log('  处置：先判断是"同一职责的两半"（应合并/搬迁）还是"双向依赖"（应拆接口）。');
  }
}

if (strict && pairs.some((p) => p.ratio >= 0.7)) process.exit(1);
