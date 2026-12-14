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

// ---- CMake 源列表覆盖（#270 教训：path/redirect.cpp 漏登记 → ld undefined symbol）----
const cmakePath = path.join(CPP, 'CMakeLists.txt');
if (fs.existsSync(cmakePath)) {
  const cm = fs.readFileSync(cmakePath, 'utf8');
  const listed = new Set(
    [...cm.matchAll(/^\s*([A-Za-z0-9_/-]+\.cpp)\s*$/gm)].map((m) => m[1]),
  );
  // native-hook.cpp 在 CMakeLists 的行首有缩进；正则已覆盖。这里再算一次磁盘上的 cpp
  const onDisk = [];
  (function walk(d) {
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) walk(p);
      else if (e.name.endsWith('.cpp')) onDisk.push(path.relative(CPP, p).split(path.sep).join('/'));
    }
  })(CPP);
  const notListed = onDisk.filter((f) => !listed.has(f));
  const listedMissing = [...listed].filter((f) => !fs.existsSync(path.join(CPP, f)));
  if (notListed.length || listedMissing.length) {
    console.error(`✗ CMakeLists 源列表与磁盘不一致：磁盘未登记 ${notListed.length}，登记了但不存在 ${listedMissing.length}`);
    for (const f of notListed) console.error(`  + 未登记: ${f}`);
    for (const f of listedMissing) console.error(`  - 不存在: ${f}`);
    process.exit(1);
  }
  console.log(`✓ CMakeLists 源列表覆盖全部 ${onDisk.length} 个 .cpp`);
}
