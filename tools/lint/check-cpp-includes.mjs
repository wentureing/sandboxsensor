#!/usr/bin/env node
/**
 * 静态检查：native cpp 目录里 `#include "..."` 的相对路径是否真的存在（毫秒级）。
 *
 * 为什么需要：拆 TU/搬目录后，最容易漏改的是相对 include —— 本地看不出，
 * 要等 container-build 跑 4 分钟才报 `fatal error: ... file not found`（2026-12-14 T2 已踩）。
 *
 * 用法：node tools/lint/check-cpp-includes.mjs [cpp 目录]
 * 规则：引号 include 必须能按「相对当前文件」或「相对 cpp 根」解析到文件；
 *       `core/diag/diag_channels.inc` 等生成物同样按此检查。
 */
import fs from 'node:fs';
import path from 'node:path';
import process from 'node:process';

const ROOT = path.resolve(import.meta.dirname, '..', '..');
const CPP = path.resolve(
  ROOT,
  process.argv[2] || path.join('_ref', 'ShitJumpingVM', 'core', 'hook', 'src', 'main', 'cpp'),
);

const files = [];
(function walk(d) {
  for (const e of fs.readdirSync(d, { withFileTypes: true })) {
    const p = path.join(d, e.name);
    if (e.isDirectory()) walk(p);
    else if (/\.(cpp|h|inc)$/.test(e.name)) files.push(p);
  }
})(CPP);

const missing = [];
for (const f of files) {
  const text = fs.readFileSync(f, 'utf8');
  const re = /^\s*#\s*include\s+"([^"]+)"/gm;
  let m;
  while ((m = re.exec(text))) {
    const inc = m[1];
    const a = path.resolve(path.dirname(f), inc);
    const b = path.resolve(CPP, inc);
    if (!fs.existsSync(a) && !fs.existsSync(b)) {
      const line = text.slice(0, m.index).split('\n').length;
      missing.push({ file: path.relative(ROOT, f), line, inc });
    }
  }
}

if (missing.length) {
  console.error(`✗ 未解析的引号 include：${missing.length}`);
  for (const x of missing) console.error(`  ${x.file}:${x.line}  #include "${x.inc}"`);
  process.exit(1);
}
console.log(`✓ cpp include 路径全部可解析（${files.length} 个文件）`);
