#!/usr/bin/env node
// 过度设计检测：**能工作，但存在不必要的复杂**（用户对"垃圾契约"的定义）。
//
// 与 dead-api.mjs 的区别：那个查"没人用"，这个查"用了但绕"。
//
// 五类信号：
//   R1 单实现接口        —— 抽象没换来多实现（排除测试内的 fake）
//   R2 单调用点私有函数  —— 抽出来只有 1 处调用，拆开反而要多跳一处
//   R3 只在测试用 public —— 生产 0 引用、测试有 ⇒ 为测试扩大了 API
//   R4 未用参数          —— 参数在函数体内没出现（"将来可能用"）
//   R5 只传参包装        —— fun a(x) = b(x) / return b(x)，参数原样传递
//
// 用法：node tools/metrics/over-engineering.mjs --repo _ref/ShitJumpingVM [--show R1,R2]
// 退出码：默认 0（report only）；--strict 时 R1+R3 非空则 1。

import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, basename } from 'node:path';

const argv = process.argv.slice(2);
const arg = (n, d) => { const i = argv.indexOf(n); return i >= 0 ? argv[i + 1] : d; };
const repo = arg('--repo', '_ref/ShitJumpingVM');
const show = (arg('--show', 'R1,R2,R3,R5')).split(',').map((s) => s.trim());
const strict = argv.includes('--strict');

const roots = ['core', 'app', 'feature'];
const files = [];
function walk(dir) {
  let entries;
  try { entries = readdirSync(dir); } catch { return; }
  for (const e of entries) {
    const p = join(dir, e);
    const st = statSync(p);
    if (st.isDirectory()) { if (e !== 'build') walk(p); }
    else if (e.endsWith('.kt')) files.push(p);
  }
}
for (const r of roots) walk(join(repo, r));

const main = new Map();   // 生产源码
const test = new Map();   // 测试源码
for (const f of files) {
  const text = readFileSync(f, 'utf8');
  (f.includes(`${join('src', 'test')}`) ? test : main).set(f, text);
}

const mainText = [...main.values()].join('\n');
const testText = [...test.values()].join('\n');
const rel = (f) => relative(repo, f);

// ---------- R1 单实现接口 ----------
function r1() {
  const ifaces = [];
  for (const [f, t] of main) {
    const re = /^(?:public\s+)?interface\s+(\w+)/gm;
    let m;
    while ((m = re.exec(t))) ifaces.push({ name: m[1], file: f });
  }
  const out = [];
  for (const it of ifaces) {
    // 实现：`: Name` / `: Name,` / `: A(), Name`（排除 interface 声明行本身）
    const implRe = new RegExp(`^\\s*(?:(?:public|internal|private|abstract|open|sealed|data|inner)\\s+)*class\\s+\\w+[^\\n]*?[:,]\\s*[^\\n]*\\b${it.name}\\b`, 'gm');
    const impls = [];
    for (const [f, t] of main) {
      const mm = t.match(implRe) || [];
      for (const x of mm) impls.push({ file: f, decl: x.trim() });
    }
    const testImpl = (testText.match(new RegExp(`\\b${it.name}\\b`, 'g')) || []).length;
    if (impls.length === 0 && testImpl > 0) {
      out.push({ ...it, impls: 0, note: `只有测试里的 fake（测试引用 ${testImpl} 次）` });
    } else if (impls.length === 1) {
      out.push({ ...it, impls: 1, note: `唯一实现：${rel(impls[0].file)}` });
    }
  }
  return out;
}

// ---------- R2 单调用点私有函数 / R5 只传参包装 ----------
function r2r5() {
  const single = [];
  const wrapper = [];
  for (const [f, t] of main) {
    if (/\@Composable/.test(t)) continue;
    const lines = t.split('\n');
    for (let i = 0; i < lines.length; i++) {
      const l = lines[i];
      const m = l.match(/^\s*(private|internal)\s+(?:suspend\s+)?fun\s+(\w+)\s*\(([^)]*)\)/);
      if (!m) continue;
      const name = m[2];
      const params = m[3].split(',').map((s) => s.trim().split(':')[0].trim()).filter(Boolean);
      const uses = (mainText.match(new RegExp(`\\b${name}\\s*\\(`, 'g')) || []).length;
      // R2：只有"单调用 + 函数体极短（≤3 行）"才算为拆而拆
      const bodyLines = [];
      for (let j = i + 1; j < Math.min(i + 8, lines.length); j++) {
        bodyLines.push(lines[j]);
        if (/^\s*\}\s*$/.test(lines[j])) break;
      }
      if (uses <= 2 && bodyLines.length <= 4) single.push({ name, file: f, line: i + 1, uses });

      // R5：函数体**只有一行**且是 `= other.x(<同名参数>)` 或 `return other.x(...)`
      const nextLine = (lines[i + 1] || '').trim();
      const isExprBody = /\)\s*=\s*\w+(\.\w+)*\s*\(/.test(l);
      const isOneLineReturn =
        /^return\s+\w+(\.\w+)*\s*\([^)]*\)\s*;?$/.test(nextLine) &&
        /^\s*\}\s*$/.test((lines[i + 2] || '').trim());
      if (isExprBody || isOneLineReturn) {
        const body = isExprBody ? l : nextLine;
        const w = body.match(/(?:=\s*|\breturn\s+)(\w+(?:\.\w+)*)\s*\(([^)]*)\)/);
        if (w) {
          const callArgs = w[2].split(',').map((s) => s.trim()).filter(Boolean);
          if (callArgs.length > 0 && callArgs.every((a) => params.includes(a))) {
            wrapper.push({ name, file: f, line: i + 1, to: w[1], args: callArgs.length });
          }
        }
      }
    }
  }
  return { single, wrapper };
}

// ---------- R3 只在测试用 public ----------
function r3() {
  const out = [];
  for (const [f, t] of main) {
    if (/\@Composable/.test(t)) continue;
    const re = /^(?:public\s+)?(?:fun|val|var)\s+(\w+)/gm;
    let m;
    while ((m = re.exec(t))) {
      const name = m[1];
      if (name.length < 4) continue;
      const prod = (mainText.match(new RegExp(`\\b${name}\\b`, 'g')) || []).length;
      const tes = (testText.match(new RegExp(`\\b${name}\\b`, 'g')) || []).length;
      if (prod <= 1 && tes >= 1) out.push({ name, file: f, prod, tes });
    }
  }
  return out;
}

// ---------- R4 未用参数 ----------
function r4() {
  const out = [];
  for (const [f, t] of main) {
    if (/\@Composable/.test(t)) continue;
    const lines = t.split('\n');
    for (let i = 0; i < lines.length; i++) {
      const m = lines[i].match(/^\s*(?:private|internal|public)?\s*(?:suspend\s+)?fun\s+(\w+)\s*\(([^)]*)\)/);
      if (!m) continue;
      const params = m[2].split(',').map((s) => s.trim().split(':')[0].trim()).filter((s) => s && !s.startsWith('@'));
      if (!params.length) continue;
      // 取函数体：到下一个同缩进的 }（粗略 15 行）
      const body = lines.slice(i, i + 15).join(' ');
      const unused = params.filter((p) => {
        const base = p.replace(/^(vararg|val|var)\s+/, '');
        return !new RegExp(`\\b${base}\\b`).test(body.replace(new RegExp(`fun\\s+\\w+\\s*\\([^)]*\\)`), ''));
      });
      if (unused.length) out.push({ fn: m[1], file: f, line: i + 1, unused });
    }
  }
  return out;
}

const R1 = show.includes('R1') ? r1() : [];
const { single: R2, wrapper: R5 } = (show.includes('R2') || show.includes('R5')) ? r2r5() : { single: [], wrapper: [] };
const R3 = show.includes('R3') ? r3() : [];
const R4 = show.includes('R4') ? r4() : [];

console.log(`仓库: ${repo}（生产 ${main.size} 文件 / 测试 ${test.size} 文件）\n`);

if (show.includes('R1')) {
  console.log(`== R1 单实现接口（或无生产实现）: ${R1.length} ==`);
  for (const r of R1) console.log(`  ${r.name.padEnd(30)} ${rel(r.file)}  — ${r.note}`);
  console.log('');
}
if (show.includes('R2')) {
  console.log(`== R2 单调用点私有/内部函数: ${R2.length} ==`);
  for (const r of R2.slice(0, 20)) console.log(`  ${r.name.padEnd(30)} uses=${r.uses}  ${rel(r.file)}:${r.line}`);
  console.log('');
}
if (show.includes('R5')) {
  console.log(`== R5 只传参包装: ${R5.length} ==`);
  for (const r of R5.slice(0, 20)) console.log(`  ${r.name.padEnd(30)} -> ${r.to}(${r.args})  ${rel(r.file)}:${r.line}`);
  console.log('');
}
if (show.includes('R3')) {
  console.log(`== R3 只在测试用 public: ${R3.length} ==`);
  for (const r of R3.slice(0, 20)) console.log(`  ${r.name.padEnd(30)} prod=${r.prod} test=${r.tes}  ${rel(r.file)}`);
  console.log('');
}
if (show.includes('R4')) {
  console.log(`== R4 未用参数: ${R4.length} ==`);
  for (const r of R4.slice(0, 20)) console.log(`  ${r.fn}(${r.unused.join(',')})  ${rel(r.file)}:${r.line}`);
  console.log('');
}

const hard = R1.length + R3.length;
console.log(`合计：R1+R3（硬信号）= ${hard}；R2/R4/R5（提示）= ${R2.length + R4.length + R5.length}`);
if (strict && hard > 0) process.exit(1);
