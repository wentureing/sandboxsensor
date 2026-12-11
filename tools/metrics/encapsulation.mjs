#!/usr/bin/env node
// 封装度 / "Tell, Don't Ask" 度量：这个类是「拥有行为的对象」，还是「被外部指挥的工具箱」？
//
// 判据（越靠右越像"被指挥"）：
//   - pub/priv 比例高       ⇒ 暴露内部细节，外部自己组合流程
//   - getter 占比高         ⇒ 外部 "ask"（拿状态自己算）而不是 "tell"（让对象做）
//   - 纯转发函数多           ⇒ 函数体只有 `return other.xxx(...)`，类本身不拥有行为
//   - 平均扇入高 + 函数都很短 ⇒ 工具箱：谁都可以拿它的函数去拼流程
//
// 用法：node tools/metrics/encapsulation.mjs --repo _ref/ShitJumpingVM [--top 20] [--min-lines 120]
// 退出码：默认 0（report only）；--strict 时"纯转发 >30% 或 getter >40%"的类视为失败。

import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, basename } from 'node:path';

const argv = process.argv.slice(2);
const arg = (n, d) => { const i = argv.indexOf(n); return i >= 0 ? argv[i + 1] : d; };
const repo = arg('--repo', '_ref/ShitJumpingVM');
const topN = parseInt(arg('--top', '20'), 10);
const minLines = parseInt(arg('--min-lines', '120'), 10);
const strict = argv.includes('--strict');

const roots = ['core', 'app', 'feature'];
const files = [];
function walk(dir) {
  for (const e of readdirSync(dir)) {
    const p = join(dir, e);
    const st = statSync(p);
    if (st.isDirectory()) { if (e !== 'build' && e !== 'test') walk(p); }
    else if (e.endsWith('.kt')) files.push(p);
  }
}
for (const r of roots) { try { walk(join(repo, r)); } catch { /* 目录不存在时跳过 */ } }

const sources = new Map();
for (const f of files) sources.set(f, readFileSync(f, 'utf8'));

/** 提取每个 class/object 的函数签名（含可见性）与函数体是否"纯转发"。 */
function classesOf(text) {
  const lines = text.split('\n');
  const out = [];
  const re = /^\s*(?:internal |private |protected )?(?:abstract |open |sealed |data |enum |annotation )*(class|object|interface) (\w+)/;
  for (let i = 0; i < lines.length; i++) {
    const m = lines[i].match(re);
    if (!m) continue;
    const name = m[2];
    // 找类体范围：从匹配行开始按大括号计数
    let depth = 0, started = false, end = i;
    for (let j = i; j < lines.length; j++) {
      for (const ch of lines[j]) {
        if (ch === '{') { depth++; started = true; }
        else if (ch === '}') { depth--; }
      }
      if (started && depth === 0) { end = j; break; }
    }
    const body = lines.slice(i, end + 1);
    const fns = [];
    for (let k = 1; k < body.length; k++) {
      const fm = body[k].match(/^\s{4,}(private |internal |protected |)(?:suspend )?fun ([A-Za-z_]\w*)\s*\(/);
      if (!fm) continue;
      const vis = fm[1].trim() || 'public';
      const fname = fm[2];
      // 函数体：从签名行到下一个同缩进的 } 或空行（粗略）
      let fi = k, fe = k;
      let d2 = 0, s2 = false;
      for (let j = k; j < body.length; j++) {
        for (const ch of body[j]) { if (ch === '{') { d2++; s2 = true; } else if (ch === '}') d2--; }
        if (s2 && d2 === 0) { fe = j; break; }
        if (!s2 && j > k && body[j].trim() === '') { fe = j; break; }
      }
      const fbody = body.slice(fi, fe + 1).join('\n');
      const bodyLines = fbody.split('\n').filter((l) => l.trim() && !l.trim().startsWith('//'));
      const isGetter = /^(get|is|has)[A-Z_]/.test(fname);
      // 纯转发：块体 `return other.x(...)`，或表达式体 `= other.x(...)`；不含分支
      const isTrivialForward =
        !/if\b|when\b|\?/.test(fbody) &&
        (/=\s*\w+\.\w+\s*\(/.test(fbody) || /return\s+\w+\.\w+\s*\(/.test(fbody)) &&
        bodyLines.length <= 3;
      fns.push({ name: fname, vis, isGetter, isTrivialForward });
    }
    out.push({ name, line: i + 1, lines: end - i + 1, fns });
  }
  return out;
}

const all = [];
for (const [f, text] of sources) {
  for (const c of classesOf(text)) all.push({ ...c, file: f });
}

/** 外部调用点：文件名与函数名（粗粒度，`\\.name(`），排除自身文件。 */
function externalCalls(className, fnName, selfFile) {
  let n = 0;
  const re = new RegExp(`\\.${fnName}\\s*\\(`, 'g');
  for (const [f, text] of sources) {
    if (f === selfFile) continue;
    n += (text.match(re) || []).length;
  }
  return n;
}

const rows = all
  .filter((c) => c.lines >= minLines)
  .map((c) => {
    const pub = c.fns.filter((x) => x.vis === 'public').length;
    const priv = c.fns.filter((x) => x.vis !== 'public').length;
    const getters = c.fns.filter((x) => x.vis === 'public' && x.isGetter).length;
    const forwards = c.fns.filter((x) => x.isTrivialForward).length;
    const calls = c.fns.filter((x) => x.vis === 'public')
      .reduce((s, x) => s + externalCalls(c.name, x.name, c.file), 0);
    return {
      ...c, pub, priv, getters, forwards, calls,
      getterPct: pub ? getters / pub : 0,
      forwardPct: pub ? forwards / pub : 0,
      pubPriv: priv ? pub / priv : (pub ? 99 : 0),
      fanIn: pub ? calls / pub : 0,
    };
  })
  .sort((a, b) => b.pub - a.pub);

const pct = (v) => `${(v * 100).toFixed(0).padStart(3)}%`;

console.log(`仓库: ${repo}`);
console.log(`扫描: ${files.length} 个 .kt，${rows.length} 个类（≥${minLines} 行）\n`);
console.log('类                                    文件        行数  pub priv  外部调用 平均扇入 getter 转发 判定');
const flagged = [];
for (const r of rows.slice(0, topN)) {
  const flags = [];
  if (r.getterPct > 0.4 && r.pub >= 5) flags.push('ask>40%');
  if (r.forwardPct > 0.3 && r.pub >= 5) flags.push('纯转发>30%');
  if (r.pubPriv > 1 && r.pub >= 10) flags.push('pub/priv>1');
  if (flags.length) flagged.push({ r, flags });
  console.log(
    `${r.name.padEnd(36).slice(0, 36)} ${basename(r.file).padEnd(10).slice(0, 10)} ` +
      `${String(r.lines).padStart(4)} ${String(r.pub).padStart(4)} ${String(r.priv).padStart(4)} ` +
      `${String(r.calls).padStart(8)} ${r.fanIn.toFixed(1).padStart(8)} ${pct(r.getterPct)} ${pct(r.forwardPct)} ` +
      (flags.length ? `⚠ ${flags.join(',')}` : '✓'),
  );
}

console.log(`\n⚠ ${flagged.length} 个类更像「被外部指挥的工具箱 / 状态容器」；其余更像「拥有行为的对象」。`);
if (flagged.length) {
  console.log('  处置优先级：纯转发>30%（说明它不拥有行为）> getter>40%（外部在 ask）> pub/priv>1（暴露过多）。');
  console.log('  注意：DTO/数据类/枚举天然 getter 高，不适用本判据（--min-lines 已过滤掉小类）。');
}
if (strict && flagged.length) process.exit(1);
