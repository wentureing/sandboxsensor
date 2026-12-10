#!/usr/bin/env node
// 同签名 + 同实现体 函数检测（零外部依赖）。
//
// 为什么需要它：jscpd 按 token 数设阈值（min-tokens 30），**抓不到"2 行的短复制"**。
// 本项目已实测：SystemServiceProxyManager.kt 里有 10 份完全相同的
// `private fun invokeOriginal(method, args) { return if (args != null) ... }`，
// 而 jscpd strict/weak 都是 0 命中。
//
// 判据：函数名 + 参数表（规范化后）相同，且函数体（去空白/注释）相同 ⇒ 一份重复。
// 用法：node tools/metrics/dup-funcs.mjs --repo _ref/ShitJumpingVM [--json out.json] [--min-lines 1]
// 退出码：0（report only）；加 --strict 时有重复则 1。

import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const argv = process.argv.slice(2);
const repoArg = argv.indexOf('--repo');
const repo = repoArg >= 0 ? argv[repoArg + 1] : '_ref/ShitJumpingVM';
const jsonArg = argv.indexOf('--json');
const jsonOut = jsonArg >= 0 ? argv[jsonArg + 1] : null;
const strict = argv.includes('--strict');

if (!fs.existsSync(repo)) {
  console.error(`仓库不存在: ${repo}`);
  process.exit(2);
}

function walk(dir, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) {
      if (e.name === 'build' || e.name === '.git') continue;
      walk(p, out);
    } else if (e.name.endsWith('.kt')) out.push(p);
  }
  return out;
}

/** 规范化：去注释、折叠空白。 */
function normalize(code) {
  return code
    .replace(/\/\*[\s\S]*?\*\//g, ' ')
    .replace(/\/\/[^\n]*/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * 极简 Kotlin 函数提取（只处理块体 + 表达式体）：
 *  - 识别 `fun name(...)` 的签名，按括号配平找到参数表结束
 *  - 若紧随 `{`，按花括号配平取函数体
 *  - 若紧随 `=`，取到行尾（或到下一个 fun/类的边界）
 */
function extractFunctions(src) {
  const fns = [];
  const re = /(?:^|\n)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:(?:public|private|internal|protected|override|open|abstract|suspend|inline|operator|infix)\s+)*fun\s+(?:<[^>]*>\s*)?(\w+)\s*\(/g;
  let m;
  while ((m = re.exec(src))) {
    const name = m[1];
    const nameEnd = m.index + m[0].length; // 指向 '(' 之后
    // 参数表配平
    let i = nameEnd;
    let depth = 1;
    while (i < src.length && depth > 0) {
      const c = src[i];
      if (c === '(') depth++;
      else if (c === ')') depth--;
      else if (c === '"') {
        i++;
        while (i < src.length && src[i] !== '"') {
          if (src[i] === '\\') i++;
          i++;
        }
      }
      i++;
    }
    const params = normalize(src.slice(nameEnd, i - 1));
    // 跳过返回类型，找 `{` 或 `=`
    let j = i;
    while (j < src.length && src[j] !== '{' && src[j] !== '=' && src[j] !== '\n') j++;
    // 处理换行后再出现 { 的情况
    if (src[j] === '\n') {
      let k = j;
      while (k < src.length && /\s/.test(src[k])) k++;
      if (src[k] === '{') j = k;
      else if (src[k] === '=') j = k;
    }
    let body = '';
    if (src[j] === '{') {
      let depth2 = 0;
      let k = j;
      while (k < src.length) {
        const c = src[k];
        if (c === '"') {
          k++;
          while (k < src.length && src[k] !== '"') {
            if (src[k] === '\\') k++;
            k++;
          }
        } else if (c === '{') depth2++;
        else if (c === '}') {
          depth2--;
          if (depth2 === 0) {
            k++;
            break;
          }
        }
        k++;
      }
      body = src.slice(j, k);
    } else if (src[j] === '=') {
      let k = j;
      while (k < src.length && src[k] !== '\n') k++;
      body = src.slice(j, k);
    } else {
      continue; // 无体（abstract / 接口声明）
    }
    const normalizedBody = normalize(body);
    if (!normalizedBody || normalizedBody === '{}') continue;
    fns.push({
      name,
      params,
      body: normalizedBody,
      bodyLines: body.split('\n').length,
      line: src.slice(0, m.index).split('\n').length,
      key: crypto
        .createHash('sha1')
        .update(`${name}|${params}|${normalizedBody}`)
        .digest('hex')
        .slice(0, 12),
    });
    re.lastIndex = j + 1;
  }
  return fns;
}

const files = walk(path.join(repo, 'core')).concat(walk(path.join(repo, 'app'))).concat(walk(path.join(repo, 'feature')));
const groups = new Map(); // key -> {name, params, body, sites[]}
let totalFns = 0;

for (const f of files) {
  const src = fs.readFileSync(f, 'utf8');
  const rel = path.relative(repo, f).replace(/\\/g, '/');
  for (const fn of extractFunctions(src)) {
    if (fn.bodyLines < 1) continue;
    totalFns++;
    const g = groups.get(fn.key) || { name: fn.name, params: fn.params, body: fn.body, sites: [] };
    g.sites.push({ file: rel, line: fn.line, lines: fn.bodyLines });
    groups.set(fn.key, g);
  }
}

const dups = [...groups.values()]
  .filter((g) => g.sites.length >= 2)
  .sort((a, b) => b.sites.length * b.sites[0].lines - a.sites.length * a.sites[0].lines);

const dupFns = dups.reduce((s, g) => s + g.sites.length, 0);
const dupLines = dups.reduce((s, g) => s + (g.sites.length - 1) * g.sites[0].lines, 0);

console.log(`仓库: ${repo}`);
console.log(`Kotlin 函数: ${totalFns} 个，文件: ${files.length} 个`);
console.log(`同签名 + 同实现体: ${dups.length} 组 / 涉及 ${dupFns} 处 / 可消除约 ${dupLines} 行（保留 1 份）\n`);

for (const g of dups.slice(0, 15)) {
  console.log(`  ${g.name}(${g.params.slice(0, 60)})  ×${g.sites.length}  [体 ${g.sites[0].lines} 行]`);
  for (const s of g.sites.slice(0, 6)) console.log(`      ${s.file}:${s.line}`);
  if (g.sites.length > 6) console.log(`      … 另有 ${g.sites.length - 6} 处`);
  console.log(`      实现: ${g.body.slice(0, 110)}`);
  console.log('');
}

if (jsonOut) {
  fs.writeFileSync(jsonOut, JSON.stringify({ repo, totalFns, dups }, null, 2));
  console.log(`JSON → ${jsonOut}`);
}

process.exit(strict && dups.length ? 1 : 0);
