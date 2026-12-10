#!/usr/bin/env node
// 按 .gitattributes 的 `text eol=lf` 规则，把工作区里**实际是 CRLF / 混合**的文件归一化成 LF。
//
// 背景（2026-12-10）：
//   `.gitattributes` 已经写了 `* text=auto eol=lf`，但工作区仍有 14 篇 md 是 CRLF 或混合换行
//   （历史原因：早期在 Windows 下用 Set-Content / Out-File 写过）。
//   于是每次 `git add` 都会警告 "CRLF will be replaced by LF the next time Git touches it"。
//
// 用法：
//   node tools/tmp/normalize-eol.mjs --dry          # 只报告，不改
//   node tools/tmp/normalize-eol.mjs --write        # 实际归一化
//   node tools/tmp/normalize-eol.mjs --write --root docs
//
// 安全约束（重要）：
//   · 只处理扩展名在 SAFE_EXT 里的文件（纯文本、且 .gitattributes 要求 LF）
//   · 跳过 *.bat / gradlew.bat（.gitattributes 要求 CRLF）
//   · 跳过二进制（按扩展名白名单，不猜内容）
//   · 幂等：已经是纯 LF 的文件不重写（避免无谓的 mtime 变化）

import fs from 'node:fs';
import path from 'node:path';

const SAFE_EXT = new Set([
  '.md', '.mjs', '.js', '.ps1', '.kt', '.kts', '.java', '.cpp', '.h', '.xml',
  '.json', '.yml', '.yaml', '.txt', '.diff', '.gradle', '.properties', '.sh',
]);
/** .gitattributes 明确要求 CRLF 的，绝不能转 */
const FORCE_CRLF = new Set(['.bat']);

const argv = process.argv.slice(2);
const write = argv.includes('--write');
const rootIdx = argv.indexOf('--root');
const roots = rootIdx >= 0 ? [argv[rootIdx + 1]] : ['docs', 'probe', 'tools', 'app', 'feature', 'core'];

function walk(dir, out = []) {
  let entries;
  try {
    entries = fs.readdirSync(dir, { withFileTypes: true });
  } catch {
    return out;
  }
  for (const e of entries) {
    if (e.name === '.git' || e.name === 'node_modules' || e.name === 'build') continue;
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p, out);
    else out.push(p);
  }
  return out;
}

/** 分类：'lf' 纯 LF / 'crlf' 纯 CRLF / 'mixed' 混合 / 'none' 无换行 */
function classify(buf) {
  let hasCRLF = false;
  let hasBareLF = false;
  for (let i = 0; i < buf.length; i++) {
    if (buf[i] === 13) {
      if (buf[i + 1] === 10) {
        hasCRLF = true;
        i++;
      }
    } else if (buf[i] === 10) {
      hasBareLF = true;
    }
  }
  if (hasCRLF && hasBareLF) return 'mixed';
  if (hasCRLF) return 'crlf';
  if (hasBareLF) return 'lf';
  return 'none';
}

const report = { crlf: [], mixed: [], lf: 0, none: 0, skipped: 0 };
const files = [];
for (const r of roots) files.push(...walk(r));

for (const f of files) {
  const ext = path.extname(f).toLowerCase();
  if (FORCE_CRLF.has(ext)) {
    report.skipped++;
    continue;
  }
  if (!SAFE_EXT.has(ext)) {
    report.skipped++;
    continue;
  }
  let buf;
  try {
    buf = fs.readFileSync(f);
  } catch {
    report.skipped++;
    continue;
  }
  const kind = classify(buf);
  if (kind === 'lf' || kind === 'none') {
    if (kind === 'lf') report.lf++;
    else report.none++;
    continue;
  }
  report[kind].push(f);
  if (write) {
    // 只把 CRLF 转 LF；不动其它字节（BOM 保留原样）
    const out = Buffer.alloc(buf.length);
    let n = 0;
    for (let i = 0; i < buf.length; i++) {
      if (buf[i] === 13 && buf[i + 1] === 10) continue; // 丢掉 CR
      out[n++] = buf[i];
    }
    fs.writeFileSync(f, out.subarray(0, n));
  }
}

console.log(`扫描 ${files.length} 个文件（root: ${roots.join(', ')}）`);
console.log(`  纯 LF      ${report.lf}`);
console.log(`  无换行     ${report.none}`);
console.log(`  跳过       ${report.skipped}（*.bat / 非白名单扩展名）`);
console.log(`  === 需要归一化 ===`);
console.log(`  纯 CRLF    ${report.crlf.length}${report.crlf.length ? ':' : ''}`);
for (const f of report.crlf) console.log(`      ${f}`);
console.log(`  混合       ${report.mixed.length}${report.mixed.length ? ':' : ''}`);
for (const f of report.mixed) console.log(`      ${f}`);

const todo = report.crlf.length + report.mixed.length;
if (write) {
  console.log('');
  console.log(`✓ 已把 ${todo} 个文件归一化为 LF`);
} else if (todo) {
  console.log('');
  console.log(`（dry run）加 --write 实际转换这 ${todo} 个文件`);
}
