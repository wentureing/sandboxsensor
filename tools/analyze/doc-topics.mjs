#!/usr/bin/env node
// 文档主题词挖掘：按「文件夹 × 修改时间窗口」限定范围，提取主题词并找文档间的主题重叠。
//
// 目的（用户口径）：回答"这批文档在讲什么"、"哪些词是真正的主线"、"同一个词跨了哪些目录"。
//
// 方法（零依赖）：
//   1) 中文按 2–4 字 n-gram 切分（不用词典）；英文/标识符按 token
//   2) 停用词 + 纯数字过滤
//   3) TF-IDF（每篇文档 vs 语料）
//   4) 按目录聚合 Top 主题词；再输出「主题词 → 出现在哪些目录/文档」
//
// 用法：
//   node tools/analyze/doc-topics.mjs --root docs [--since 2026-11-25] [--top 25]
//   node tools/analyze/doc-topics.mjs --root docs --dirs 主题,架构 --top 20

import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, basename, dirname } from 'node:path';

const argv = process.argv.slice(2);
const arg = (n, d) => { const i = argv.indexOf(n); return i >= 0 ? argv[i + 1] : d; };
const root = arg('--root', 'docs');
const since = arg('--since', null);          // 只看该日期后修改的文档
const onlyDirs = arg('--dirs', null);        // 逗号分隔的一级目录过滤
const topN = parseInt(arg('--top', '25'), 10);
const topDocs = parseInt(arg('--top-docs', '10'), 10);
const logFile = arg('--log-file', null);     // 预导出的 git log（沙箱里不能 spawn git）

const dirFilter = onlyDirs ? new Set(onlyDirs.split(',').map((s) => s.trim())) : null;

// ---- 收集文档（可选：按 git 修改时间过滤）----
const files = [];
function walk(dir) {
  let entries;
  try { entries = readdirSync(dir); } catch { return; }
  for (const e of entries) {
    const p = join(dir, e);
    const st = statSync(p);
    if (st.isDirectory()) walk(p);
    else if (e.endsWith('.md')) files.push(p);
  }
}
walk(root);

let docs = files.map((p) => ({ path: p, dir: dirname(relative(root, p)).split(/[\\/]/)[0] || '.' }));
if (dirFilter) docs = docs.filter((d) => dirFilter.has(d.dir));
if (since) {
  if (!logFile) {
    console.error('--since 需要 --log-file（沙箱里 Node 不能 spawn git）。');
    console.error('先执行：git log --format=@@%aI --name-only -n 500 -- docs > tools/tmp/doclog.txt');
    process.exit(2);
  }
  const out = readFileSync(logFile, 'utf8');
  const lastBy = new Map();
  let curDate = null;
  for (const raw of out.split('\n')) {
    const l = raw.trim();
    if (!l) continue;
    if (l.startsWith('@@')) { curDate = l.slice(2, 12); continue; }
    if (!lastBy.has(l) && curDate) lastBy.set(l, curDate);
  }
  docs = docs.filter((d) => {
    const key = relative('.', d.path).replace(/\\/g, '/');
    const dt = lastBy.get(key);
    return dt && dt >= since;
  });
  docs.forEach((d) => { d.modified = lastBy.get(relative('.', d.path).replace(/\\/g, '/')); });
}

// ---- 分词：中文 n-gram + 标识符 ----
const STOP = new Set(('的了和是在与及或对从到为把被让使由而但则如果就都也很不没有这个那个一个我们你他她它们'
  + '可以需要应该必须可能已经正在将要还再只更最很非常另外因此所以但是然而不过而且并且因为由于'
  + '本文本册文档说明描述结论现状计划设计架构实现代码记录变更问题原因方案方法方式过程结果'
  + '一是要有在上下左右前后面里外中间时间时候情况部分内容方式地方东西相同不同一样有点'
  + '第条章节段落表格数量大小高低多少好坏新旧前面后面上面下面里面外面').split(''));

function tokens(text) {
  const out = [];
  // 去掉代码块/链接/表格分隔，减少噪声
  const clean = text
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/`[^`]*`/g, ' ')
    .replace(/https?:\/\/\S+/g, ' ')
    .replace(/[|>#*\-=+_~[\]()]/g, ' ');
  // 英文/标识符（含驼峰、下划线、点）
  for (const m of clean.match(/[A-Za-z_][A-Za-z0-9_.]{2,}/g) || []) out.push(m.toLowerCase());
  // 中文连续段 → 2–4 字 n-gram
  for (const seg of clean.match(/[\u4e00-\u9fa5]{2,}/g) || []) {
    if (seg.length <= 4) { out.push(seg); continue; }
    for (let n = 2; n <= 4; n++) {
      for (let i = 0; i + n <= seg.length; i++) {
        const g = seg.slice(i, i + n);
        if (!STOP.has(g[0]) && !STOP.has(g[g.length - 1])) out.push(g);
      }
    }
  }
  return out.filter((t) => t.length >= 2 && !STOP.has(t) && !/^\d+$/.test(t));
}

// ---- TF-IDF ----
const docTf = new Map();
const df = new Map();
for (const d of docs) {
  const text = readFileSync(d.path, 'utf8');
  const toks = tokens(text);
  const tf = new Map();
  for (const t of toks) tf.set(t, (tf.get(t) || 0) + 1);
  docTf.set(d.path, tf);
  for (const t of new Set(toks)) df.set(t, (df.get(t) || 0) + 1);
}
const N = docs.length;
const idf = (t) => Math.log((N + 1) / ((df.get(t) || 1) + 0.5));

/** 只保留在 ≥2 篇文档出现的词：单文档词是细节不是主题。 */
const minDf = 2;

/** 子串去重：若更长的词包含它且长度差 ≤2，丢弃短的（`首次启`/`次启` → 留 `首次启动`）。 */
function dedupeSubstrings(words) {
  const sorted = [...words].sort((a, b) => b[0].length - a[0].length);
  const kept = [];
  for (const w of sorted) {
    const [t] = w;
    const covered = kept.some(([k]) => k.includes(t) && k.length - t.length <= 2);
    if (!covered) kept.push(w);
  }
  return kept;
}

// 每篇文档的 top 词
const docTop = new Map();
for (const [path, tf] of docTf) {
  const scored = [...tf]
    .filter(([t]) => (df.get(t) || 0) >= minDf)
    .map(([t, n]) => [t, n * idf(t)])
    .sort((a, b) => b[1] - a[1]);
  docTop.set(path, scored.slice(0, topDocs * 2));
}

// ---- 按目录聚合 ----
const byDir = new Map();
for (const [path, scored] of docTop) {
  const dir = dirname(relative(root, path)).split(/[\\/]/)[0] || '.';
  if (!byDir.has(dir)) byDir.set(dir, new Map());
  const m = byDir.get(dir);
  for (const [t, s] of scored) m.set(t, (m.get(t) || 0) + s);
}

console.log(`语料: ${N} 篇文档${since ? `（${since} 之后修改）` : ''}；minDf=${minDf}\n`);
for (const [dir, m] of [...byDir].sort((a, b) => b[1].size - a[1].size)) {
  const raw = [...m].sort((a, b) => b[1] - a[1]).slice(0, topN * 2);
  const top = dedupeSubstrings(raw).slice(0, topN);
  console.log(`=== ${dir}（${top.length} 个主题词）===`);
  console.log('  ' + top.map(([t, s]) => `${t}(${s.toFixed(1)})`).join('  '));
  console.log('');
}

// ---- 主题词跨目录分布：哪些词是"跨主题的主线" ----
const wordDirs = new Map();
for (const [path, scored] of docTop) {
  const dir = dirname(relative(root, path)).split(/[\\/]/)[0] || '.';
  for (const [t] of scored) {
    if (!wordDirs.has(t)) wordDirs.set(t, new Set());
    wordDirs.get(t).add(dir);
  }
}
const cross = [...wordDirs].filter(([, s]) => s.size >= 3).sort((a, b) => b[1].size - a[1].size);
console.log(`=== 跨 ≥3 个目录的主题词（主线词）: ${cross.length} 个 ===`);
for (const [t, s] of cross.slice(0, topN)) {
  console.log(`  ${t.padEnd(14)} ${[...s].join(' / ')}`);
}
