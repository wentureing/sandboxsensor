#!/usr/bin/env node
// Boundary red flag 检测：**单个看有用，但整体用起来要外部打补丁**的 API。
//
// 判据来源（成熟定义，不是自创）：
//   "API forces callers to handle things they almost never need"
//   —— Boundary red flags / Leaky Abstraction
//
// 四类模式（都是"约束从被调用方漏到了调用方"）：
//   P1 前置条件外泄   if (!::x.isInitialized) / if (x == null) return   多个调用点各查一次
//   P2 防御包裹       同一 API 的多个调用点被 runCatching 包住
//   P3 类型转换样板   getSystemService(...) as? X                       调用方每次都要转
//   P4 修补类         *Fixes / *Compat / *Helper 被 >=2 处调用          专为修某类而生
//
// 与 over-engineering.mjs 的分工：
//   over-engineering = 多出来的抽象（查"多"）
//   patch-smells     = 漏出来的约束（查"漏"）
//
// 用法：node tools/metrics/patch-smells.mjs --repo _ref/ShitJumpingVM [--top 12]
// 退出码：默认 0（report only）。

import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, basename } from 'node:path';

const argv = process.argv.slice(2);
const arg = (n, d) => { const i = argv.indexOf(n); return i >= 0 ? argv[i + 1] : d; };
const repo = arg('--repo', '_ref/ShitJumpingVM');
const topN = parseInt(arg('--top', '12'), 10);

const roots = ['core', 'app', 'feature'];
const files = [];
function walk(dir) {
  let entries;
  try { entries = readdirSync(dir); } catch { return; }
  for (const e of entries) {
    const p = join(dir, e);
    const st = statSync(p);
    if (st.isDirectory()) { if (e !== 'build' && e !== 'test') walk(p); }
    else if (e.endsWith('.kt')) files.push(p);
  }
}
for (const r of roots) walk(join(repo, r));

const src = new Map();
for (const f of files) src.set(f, readFileSync(f, 'utf8'));

const bump = (m, k) => m.set(k, (m.get(k) || 0) + 1);
const p1 = new Map(), p2 = new Map(), p3 = new Map(), p4 = new Map();

for (const [f, t] of src) {
  const lines = t.split('\n');
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i];
    // P1：前置条件外泄（按符号聚合）。
    // **必须排除"初始化"模式**：`if (!::x.isInitialized) { x = ... }` 是本类自己在建依赖，
    // 不是调用方被迫处理 —— 后者才是 Boundary red flag（调用方 `return` / `?.let` / 跳过）。
    const m1 = l.match(/!::(\w+)\.isInitialized/);
    if (m1) {
      const next1 = (lines[i + 1] || '').trim();
      const next2 = (lines[i + 2] || '').trim();
      const isInit = new RegExp(`^${m1[1]}\\s*=`).test(next1) || /^\}\)?$/.test(next1);
      const assignLater = new RegExp(`\\b${m1[1]}\\s*=`).test(next1 + next2);
      if (!isInit && !assignLater) bump(p1, m1[1]);
    }
    // P2：防御包裹（按被包裹的调用名聚合；无法归因时按文件聚合，避免一个 <inline> 吞掉所有信号）
    const m2b = l.match(/runCatching\s*\{\s*(\w+)\.(\w+)\s*\(/);
    if (m2b) bump(p2, `${m2b[1]}.${m2b[2]}`);
    else if (/runCatching\s*\{/.test(l)) bump(p2, `(inline) ${relative(repo, f)}`);
    // P3：类型转换样板（按服务名聚合）
    const m3 = l.match(/getSystemService\(([^)]*)\)\s*as\?/);
    if (m3) bump(p3, m3[1].trim());
  }
}

// P4：修补类（文件名 + 被调用次数）
for (const [f, t] of src) {
  const b = basename(f, '.kt');
  if (!/(Fixes|Compat|Helper|Utils|Bridge|Wrapper|Shim)$/.test(b)) continue;
  const objName = (t.match(/^object\s+(\w+)/m) || t.match(/^class\s+(\w+)/m) || [])[1];
  if (!objName) continue;
  let calls = 0;
  for (const [g, u] of src) {
    if (g === f) continue;
    calls += (u.match(new RegExp(`\\b${objName}\\b`, 'g')) || []).length;
  }
  if (calls >= 2) p4.set(`${b} (${relative(repo, f)})`, calls);
}

const dump = (name, desc, m, unit) => {
  const rows = [...m.entries()].sort((a, b) => b[1] - a[1]).slice(0, topN);
  console.log(`== ${name} ${desc}: ${m.size} 组 ==`);
  if (!rows.length) console.log('  （无）');
  for (const [k, v] of rows) console.log(`  ${String(v).padStart(4)} ${unit}  ${k}`);
  console.log('');
};

console.log(`仓库: ${repo}（${src.size} 个生产文件）`);
console.log('判据: Boundary red flag —— "API 强迫调用方处理它们几乎不需要处理的事"\n');
dump('P1', '前置条件外泄（调用方各查一次 ⇒ 应内化）', p1, '处');
dump('P2', '防御包裹（调用方各包一次 ⇒ 应自己返回 Result / 吞异常）', p2, '处');
dump('P3', '类型转换样板（应提供 systemService<T>() 扩展）', p3, '处');
dump('P4', '修补类（专为修某类而生 ⇒ 检查能否内化）', p4, '次调用');

const total = p1.size + p2.size + p3.size + p4.size;
console.log(`合计 ${total} 组 Boundary 信号（report only，人工判定"必要偏差"还是"可内化"）`);
