#!/usr/bin/env node
// 变更耦合（change coupling）：哪些文件"总是一起改"。
//
// 为什么需要它：jscpd 看"代码长得像"，dup-funcs 看"函数体相同"，
// 但都看不到"职责耦合" —— 两个文件每次提交都一起动，说明它们之间有一条
// 隐性依赖（或一段胶水被反复同时修改）。
//
// 方法（对齐成熟工具链，2026-12-11 重写）：
//   - 时间窗口：只统计最近 N 天（默认 20；更早的历史是上游 fork 之前的，与本项目参与的重构无关）
//   - 关联规则三指标（Agrawal & Srikant 1994）：
//       support    = co / totalCommits
//       confidence = co / commits_A（A→B 有方向）
//       lift       = (co/total) / ((ca/total)·(cb/total)) = co·total/(ca·cb)
//     **lift 用来剔除"两个都高频 ⇒ 碰巧一起改"的假信号**（hub 文件）
//   - max changeset：单次提交改 >N 个 .kt 视为大重构，不计入（CodeScene 同款）
//   - min commits：文件提交数下限，过滤低频噪声
//
// 用法：
//   node tools/metrics/change-coupling.mjs --repo _ref/ShitJumpingVM [--since 90] [--min-commits 5]
//        [--min 3] [--max-changeset 30] [--top 20] [--log-file git.log]
// 退出码：默认 0（report only）；--strict 时有 lift≥2 且 conf≥50% 的 pair 则 1。

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';

const argv = process.argv.slice(2);
const arg = (name, def) => {
  const i = argv.indexOf(name);
  return i >= 0 ? argv[i + 1] : def;
};
const num = (name, def) => {
  const v = arg(name, null);
  return v === null ? def : parseInt(v, 10);
};

const repo = arg('--repo', '_ref/ShitJumpingVM');
const sinceDays = num('--since', 20);
const minCommits = num('--min-commits', 3);
const minCo = num('--min', 3);
const maxChangeset = num('--max-changeset', 30);
const top = num('--top', 20);
const commitLimit = num('--commits', 1000);
/**
 * 相邻提交合并：把**顺序相邻**的 N 个提交视为一次变更集。
 *
 * 用户口径（2026-12-11）：不用时间间隔（不可靠 —— 同一次重构可能跨几小时），
 * 改用**提交顺序**：连续 N 个提交的文件并集算一起改。
 * N=1 即"每个提交单独算"（旧行为）。
 */
const mergeCommits = Math.max(1, num('--merge-commits', 2));
const logFile = arg('--log-file', null);
const includeTests = argv.includes('--include-tests');
const strict = argv.includes('--strict');

// ---- 取 git log（带 ISO 日期；受限环境没有子进程管道，用 --log-file） ----
let log;
if (logFile) {
  log = fs.readFileSync(logFile, 'utf8');
} else {
  try {
    log = execFileSync(
      'git',
      ['-C', repo, 'log', '--format=@@%H|%aI', '--name-only', '-n', String(commitLimit), '--', 'core', 'app', 'feature'],
      { encoding: 'utf8', maxBuffer: 128 * 1024 * 1024 },
    );
  } catch (e) {
    console.error(`git log 失败: ${e.message}`);
    console.error('受限环境：git -C <repo> log --format=@@%H|%aI --name-only -n 1000 -- core app feature > git.log');
    console.error('然后：node tools/metrics/change-coupling.mjs --log-file git.log');
    process.exit(2);
  }
}

// ---- 解析 ----
const commits = [];
let cur = null;
for (const raw of log.split('\n')) {
  const line = raw.trim();
  if (!line) continue;
  if (line.startsWith('@@')) {
    const [sha, date] = line.slice(2).split('|');
    cur = { sha, date: date ? new Date(date) : null, files: [] };
    commits.push(cur);
  } else if (cur && line.endsWith('.kt')) {
    if (!includeTests && line.includes('/src/test/')) continue;
    cur.files.push(line);
  }
}

const cutoff = new Date(Date.now() - sinceDays * 24 * 3600 * 1000);

/**
 * 按**提交顺序**把相邻 N 个提交合成一个变更集（N=1 时原样返回）。
 * git log 是倒序（最新在前），所以 `slice(i, i+N)` 就是时间上相邻的一组。
 */
function mergeAdjacent(list, n) {
  if (n <= 1) return list;
  const out = [];
  for (let i = 0; i < list.length; i += n) {
    const group = list.slice(i, i + n);
    out.push({
      sha: group[0].sha,
      date: group[0].date,
      files: group.flatMap((c) => c.files),
    });
  }
  return out;
}

const merged = mergeAdjacent(commits, mergeCommits);

/** 统计一组提交：pair 共现 + 文件提交数。 */
function analyze(list) {
  const fileCommits = new Map();
  const pairCount = new Map();
  let used = 0;
  for (const c of list) {
    const files = [...new Set(c.files)].sort();
    if (files.length === 0) continue;
    // max changeset：大重构（整体移动/重命名）不计入
    if (files.length > maxChangeset) continue;
    used++;
    for (const f of files) fileCommits.set(f, (fileCommits.get(f) || 0) + 1);
    for (let i = 0; i < files.length; i++) {
      for (let j = i + 1; j < files.length; j++) {
        const key = `${files[i]}\u0000${files[j]}`;
        pairCount.set(key, (pairCount.get(key) || 0) + 1);
      }
    }
  }
  return { fileCommits, pairCount, total: used };
}

const win = analyze(merged.filter((c) => c.date && c.date >= cutoff));
const all = analyze(merged);

// ---- 组装 pair（以窗口为主，全史作对照） ----
const rows = [];
for (const [key, co] of win.pairCount) {
  if (co < minCo) continue;
  const [a, b] = key.split('\u0000');
  const ca = win.fileCommits.get(a) || 0;
  const cb = win.fileCommits.get(b) || 0;
  if (ca < minCommits || cb < minCommits) continue;
  const total = win.total || 1;
  const lift = (co * total) / (ca * cb);
  const confAB = co / ca;
  const confBA = co / cb;
  rows.push({
    a, b, co, ca, cb, lift, confAB, confBA,
    coAll: all.pairCount.get(key) || 0,
    caAll: all.fileCommits.get(a) || 0,
  });
}
rows.sort((x, y) => y.lift - x.lift || y.co - x.co);

const hot = rows.filter((r) => r.lift >= 2 && Math.max(r.confAB, r.confBA) >= 0.5);

// ---- 输出 ----
const pct = (v) => `${(v * 100).toFixed(0).padStart(3)}%`;
console.log(`仓库: ${repo}`);
console.log(
  `提交样本: ${commits.length}（最近 ${commitLimit} 次）；窗口 ${sinceDays} 天 = ${win.total} 次（已剔除 changeset>${maxChangeset} 的大重构）`,
);
console.log(`阈值: 共现≥${minCo} 且两文件各≥${minCommits} 次提交\n`);

if (!rows.length) {
  console.log('窗口内没有满足阈值的变更耦合（正常）。');
} else {
  console.log('窗口/全史  A→B  B→A  lift  文件对');
  for (const r of rows.slice(0, top)) {
    const flag = r.lift >= 2 && Math.max(r.confAB, r.confBA) >= 0.5 ? ' ⚠' : '';
    console.log(
      `${String(r.co).padStart(3)}/${String(r.coAll).padEnd(3)} ${pct(r.confAB)} ${pct(r.confBA)} ` +
        `${r.lift.toFixed(1).padStart(4)}  ${r.a} ↔ ${r.b}${flag}`,
    );
  }
  console.log(`\n⚠ ${hot.length} 组 lift≥2 且 confidence≥50%（真耦合信号，报告不失败）`);
  if (hot.length) {
    console.log('  处置：先判断是"同一职责的两半"（应合并/搬迁）还是"双向依赖"（应拆接口）。');
  }
  console.log('\n读法：lift<1 = 比随机还低（只是都改得勤）；A→B 高 = 改 A 通常也要改 B。');
}

if (strict && hot.length) process.exit(1);
