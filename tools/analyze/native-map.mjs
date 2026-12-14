#!/usr/bin/env node
/**
 * 观测脚本：把一份大 C++ 文件按「顶层定义 + 注释区块」切成结构表，回答
 * 「这个文件里现在有哪些东西、各自多大、归在哪一段」。
 *
 * 用法：
 *   node tools/analyze/native-map.mjs                     # 默认 _ref/.../cpp/native-hook.cpp
 *   node tools/analyze/native-map.mjs --file <cpp|dir>
 *   node tools/analyze/native-map.mjs --top 25            # 最大的 N 个顶层定义
 *   node tools/analyze/native-map.mjs --detail            # 每个区块的顶层定义明细
 *   node tools/analyze/native-map.mjs --coupling          # 顶层变量的跨区块引用面
 *   node tools/analyze/native-map.mjs --json              # 机器可读
 *   node tools/analyze/native-map.mjs --compare <旧文件|旧目录> [--file <新文件|新目录>]
 *       重构守卫：旧有新无的顶层函数 → 非 0 退出（搬 TU 不许丢函数）
 *
 * 口径（不做完整 C++ 解析，只数括号）：
 *   - 顶层定义 = 起始列 0、花括号配平到 0 的那一段（函数 / struct / namespace / enum）
 *   - 顶层声明 = 以 `;` 结束、花括号不配平的那一段（全局变量 / typedef / 前向声明）
 *   - 区块标题 = 列 0 的 `// ====` / `// ----` 注释行
 *   - 预处理行（`#`）不算定义
 */
import fs from 'node:fs';
import path from 'node:path';
import process from 'node:process';

const ROOT = path.resolve(import.meta.dirname, '..', '..');
const args = process.argv.slice(2);
const getArg = (n, d) => {
  const i = args.indexOf(n);
  return i >= 0 && args[i + 1] ? args[i + 1] : d;
};
const FILE = path.resolve(
  ROOT,
  getArg('--file', path.join('_ref', 'ShitJumpingVM', 'core', 'hook', 'src', 'main', 'cpp', 'native-hook.cpp')),
);
const TOP = Number(getArg('--top', '20'));
const JSON_OUT = args.includes('--json');

const COMPARE = getArg('--compare', '');

/**
 * 重构守卫：对比「旧快照」与「当前文件/目录」的顶层符号集合，确认搬迁没有丢函数。
 * 用法：node tools/analyze/native-map.mjs --compare <旧文件或旧目录> [--file <新文件或目录>]
 */
if (COMPARE) {
  const listSrc = (p) => {
    const st = fs.statSync(p);
    if (st.isFile()) return [p];
    const out = [];
    for (const e of fs.readdirSync(p, { withFileTypes: true })) {
      const f = path.join(p, e.name);
      if (e.isDirectory()) {
        if (e.name === 'test') continue;
        out.push(...listSrc(f));
      } else if (/\.(cpp|h)$/.test(e.name) && !/_test\.(cpp|h)$/.test(e.name)) out.push(f);
    }
    return out;
  };
  const collect = (p) => {
    const m = new Map();
    for (const f of listSrc(path.resolve(ROOT, p))) {
      for (const d of scanTopLevel(fs.readFileSync(f, 'utf8'))) {
        if (d.kind !== 'def') continue;
        if (!m.has(d.name)) m.set(d.name, { file: path.relative(ROOT, f), lines: d.lines });
        else m.get(d.name).lines += 0; // 同名重载只记一次
      }
    }
    return m;
  };
  const oldM = collect(COMPARE);
  const newM = collect(path.relative(ROOT, FILE));
  const missing = [...oldM.keys()].filter((k) => !newM.has(k));
  const added = [...newM.keys()].filter((k) => !oldM.has(k));
  console.log(`旧 ${COMPARE}: ${oldM.size} 个顶层定义`);
  console.log(`新 ${path.relative(ROOT, FILE)}: ${newM.size} 个顶层定义`);
  console.log(`缺失（旧有新无）: ${missing.length}`);
  for (const k of missing) console.log(`  - ${k}  (${oldM.get(k).file})`);
  console.log(`新增（新有旧无）: ${added.length}`);
  for (const k of added) console.log(`  + ${k}  (${newM.get(k).file})`);
  process.exit(missing.length ? 1 : 0);
}

const src = fs.readFileSync(FILE, 'utf8');
const lines = src.split('\n');

// ---------------------------------------------------------------- 区块标题
/** @returns {{start:number,title:string}[]} 1-based 起始行 */
function scanRegions() {
  const out = [];
  for (let i = 0; i < lines.length; i++) {
    if (/^\/\/ [=-]{4,}.*[=-]{4,}\s*$/.test(lines[i])) out.push({ start: i + 1, title: lines[i].trim() });
  }
  return out;
}

// ---------------------------------------------------------------- 顶层条目
/**
 * 逐字符扫一遍：跳过注释与字符串，按花括号深度切顶层条目。
 * @returns {{kind:'def'|'decl', name:string, start:number, end:number}[]}
 */
function scanTopLevel(src) {
  const defs = [];
  const n = src.length;
  let i = 0;
  let line = 1;
  let depth = 0;
  let stmtStart = -1;
  let stmtLine = 0;
  let sawBrace = false;
  let inBlock = false;
  let inStr = null;

  const isIdent = (c) => /[A-Za-z0-9_$]/.test(c);

  /** 从语句文本里猜名字（函数名 / 类型名 / 变量名）。 */
  function pickName(text) {
    const flat = text.replace(/\s+/g, ' ');
    const brace = flat.indexOf('{');
    const head = brace >= 0 ? flat.slice(0, brace) : flat;
    // 函数：最后一个 `)` 的配对 `(` 前面那个标识符
    const rp = head.lastIndexOf(')');
    if (rp >= 0) {
      let d = 0;
      let j = rp;
      for (; j >= 0; j--) {
        if (head[j] === ')') d++;
        else if (head[j] === '(') { d--; if (d === 0) break; }
      }
      if (j > 0) {
        let k = j - 1;
        while (k >= 0 && /\s/.test(head[k])) k--;
        const e = k + 1;
        while (k >= 0 && /[A-Za-z0-9_$:]/.test(head[k])) k--;
        const name = head.slice(k + 1, e);
        if (name) return name;
      }
    }
    const t = head.match(/\b(?:struct|class|enum(?:\s+class)?|namespace|union)\s+([A-Za-z_][A-Za-z0-9_:]*)/);
    if (t) return t[1] + ' (type)';
    const v = head.match(/([A-Za-z_][A-Za-z0-9_]*)\s*(?:\[[^\]]*\])?\s*(?:=.*)?$/);
    if (v) return v[1];
    return '(anon)';
  }

  function closeEntry(endIdx, kind) {
    const text = src.slice(stmtStart, endIdx + 1);
    const startLine = stmtLine;
    const endLine = line;
    const name = pickName(text);
    defs.push({ kind, name, start: startLine, end: endLine, lines: endLine - startLine + 1 });
  }

  let atLineStart = true;
  while (i < n) {
    const c = src[i];
    const c2 = src[i + 1];

    if (c === '\n') {
      line++;
      atLineStart = true;
      i++;
      continue;
    }

    // 块注释
    if (inBlock) {
      if (c === '*' && c2 === '/') { inBlock = false; i += 2; continue; }
      i++;
      continue;
    }
    if (!inStr && c === '/' && c2 === '*') { inBlock = true; i += 2; continue; }
    // 行注释
    if (!inStr && c === '/' && c2 === '/') {
      while (i < n && src[i] !== '\n') i++;
      continue;
    }
    // 字符串 / 字符
    if (inStr) {
      if (c === '\\') { i += 2; continue; }
      if (c === inStr) inStr = null;
      if (c === '\n') { line++; atLineStart = true; }
      i++;
      continue;
    }
    if (c === '"' || c === "'") { inStr = c; i++; continue; }

    // 预处理行：整行跳过
    if (atLineStart && c === '#') {
      while (i < n && src[i] !== '\n') i++;
      continue;
    }

    if (depth === 0) {
      if (c === '{') {
        if (stmtStart < 0) stmtStart = i;
        // 透明容器：extern "C" { / namespace X { 不当作条目，内部定义照常解析
        const head = src.slice(stmtStart, i).replace(/\/\*[\s\S]*?\*\//g, ' ').replace(/\/\/[^\n]*/g, ' ').trim();
        if (/^extern\s+"C"$/.test(head) || /^namespace\b/.test(head)) {
          stmtStart = -1;
          sawBrace = false;
          i++;
          atLineStart = false;
          continue;
        }
        depth = 1;
        sawBrace = true;
        i++;
        atLineStart = false;
        continue;
      }
      if (c === '}') {
        // 透明容器的闭合（或 #if 分支不平衡留下的孤立花括号）
        stmtStart = -1;
        sawBrace = false;
        i++;
        atLineStart = false;
        continue;
      }
      if (c === ';') {
        if (stmtStart >= 0 && !sawBrace) { closeEntry(i, 'decl'); stmtStart = -1; sawBrace = false; }
        else { stmtStart = -1; sawBrace = false; }
        i++;
        atLineStart = false;
        continue;
      }
      if (sawBrace) {
        // 刚关闭的顶层花括号
        closeEntry(i - 1, 'def');
        stmtStart = -1;
        sawBrace = false;
        atLineStart = false;
        i++;
        continue;
      }
      if (!/\s/.test(c)) {
        if (stmtStart < 0) { stmtStart = i; stmtLine = line; }
      }
      atLineStart = false;
      i++;
      continue;
    }

    // depth > 0：只跟踪花括号
    if (c === '{') depth++;
    else if (c === '}') {
      depth--;
      if (depth === 0) {
        atLineStart = false;
        closeEntry(i, 'def');
        stmtStart = -1;
        sawBrace = false;
        i++;
        continue;
      }
    }
    if (c === '\n') { line++; atLineStart = true; }
    i++;
  }
  return defs;
}

const regions = scanRegions();
const defs = scanTopLevel(src);

/** 每个条目归属的区块（最近的、起始行 <= def.start 的区块；同名区块用行号区分）。 */
function regionOf(line) {
  let cur = 'L1 (文件头)';
  for (const r of regions) {
    if (r.start <= line) cur = `L${r.start} ${r.title.replace(/^\/\/\s*/, '')}`;
    else break;
  }
  return cur;
}

// ---------------------------------------------------------------- 报表
const total = lines.length;
const byRegion = new Map();
for (const d of defs) {
  const key = regionOf(d.start);
  if (!byRegion.has(key)) byRegion.set(key, { title: key, defs: [], lines: 0 });
  byRegion.get(key).defs.push(d);
}
for (const [key, r] of byRegion) {
  r.lines = r.defs.filter((d) => d.kind === 'def').reduce((a, d) => a + d.lines, 0);
}

if (JSON_OUT) {
  console.log(JSON.stringify({ file: path.relative(ROOT, FILE), total, regions: [...byRegion.values()], top: [...defs].sort((a, b) => b.lines - a.lines).slice(0, TOP) }, null, 2));
  process.exit(0);
}

const pad = (s, w) => String(s).padEnd(w);
console.log(`file: ${path.relative(ROOT, FILE)}  总行数 ${total}  顶层条目 ${defs.length}（定义 ${defs.filter((d) => d.kind === 'def').length}）`);

console.log('\n== 区块（按顶层定义行数排序）==');
const rows = [...byRegion.values()].sort((a, b) => b.lines - a.lines);
console.log(pad('行数', 6) + pad('定义数', 8) + '标题');
for (const r of rows) console.log(pad(r.lines, 6) + pad(r.defs.filter((d) => d.kind === 'def').length, 8) + r.title.replace(/^\/\/\s*/, ''));

console.log(`\n== 最大的 ${TOP} 个顶层定义 ==`);
console.log(pad('起始行', 7) + pad('行数', 6) + pad('kind', 5) + 'name');
for (const d of [...defs].sort((a, b) => b.lines - a.lines).slice(0, TOP)) {
  console.log(pad(d.start, 7) + pad(d.lines, 6) + pad(d.kind, 5) + d.name);
}

if (args.includes('--detail')) {
  console.log('\n== 区块明细（每个区块内的顶层定义）==');
  for (const r of rows) {
    console.log(`\n[${r.title}]  ${r.lines} 行 / ${r.defs.length} 条`);
    for (const d of r.defs) console.log(`  ${pad(d.start, 6)} ${pad(d.lines, 5)} ${d.kind === 'def' ? 'fn' : 'decl'} ${d.name}`);
  }
}

if (args.includes('--coupling')) {
  // 顶层变量（g_ / real_ / ns_ / k / 形如 sd_）在各区块的引用面：跨区块越多，拆分成本越高
  const vars = defs.filter((d) => d.kind === 'decl' && /^[A-Za-z_][A-Za-z0-9_]*$/.test(d.name));
  const out = [];
  for (const v of vars) {
    const re = new RegExp(`\\b${v.name.replace(/[$]/g, '\\$')}\\b`);
    const regs = new Set();
    let hits = 0;
    for (let ln = 1; ln <= lines.length; ln++) {
      if (re.test(lines[ln - 1])) {
        hits++;
        regs.add(regionOf(ln));
      }
    }
    out.push({ name: v.name, at: v.start, regions: regs.size, hits, own: regionOf(v.start) });
  }
  out.sort((a, b) => b.regions - a.regions || b.hits - a.hits);
  console.log('\n== 顶层变量的跨区块引用面（top 40）==');
  console.log(pad('name', 34) + pad('定义行', 7) + pad('区块数', 7) + pad('出现次数', 9) + '定义所在区块');
  for (const o of out.slice(0, 40)) {
    console.log(pad(o.name, 34) + pad(o.at, 7) + pad(o.regions, 7) + pad(o.hits, 9) + o.own.slice(0, 48));
  }
  console.log(`\n顶层变量总数 ${out.length}；跨区块 ≥2 的 ${out.filter((o) => o.regions >= 2).length}；跨区块 ≥3 的 ${out.filter((o) => o.regions >= 3).length}`);
}
