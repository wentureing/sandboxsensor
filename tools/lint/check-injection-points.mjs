#!/usr/bin/env node
// 检查「可注入回调」是否都被 VirtualEngine 挂上。
//
// 为什么需要：
//   2026-12-10 排查 onGuestStarted 不生效花了三轮，代码三处看着都对，
//   实际是"注入点散落在 initialize() 的十几个 step 里，顺序错就静默跳过"。
//   这个脚本把"新增一个 var ... = null 回调却忘了挂"变成毫秒级错误。
//
// 判据（双向）：
//   ① ActivityManagerProxy 里每个 `var xxx: (...)? = null` 都必须在 VirtualEngine 里被赋值
//   ② 反之，VirtualEngine 里出现的 `ActivityManagerProxy.activeInstance?.yyy =`
//      必须在 ActivityManagerProxy 里真的有 yyy 字段（防拼错）
//
// 退出码：0 通过；1 有缺失

import fs from 'node:fs';
import path from 'node:path';

const REPO = process.argv[2] || '_ref/ShitJumpingVM';
const PROXY = path.join(
  REPO,
  'core/binder/src/main/java/com/nextvm/core/binder/proxy/ActivityManagerProxy.kt',
);
const ENGINE = path.join(
  REPO,
  'core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/VirtualEngine.kt',
);

for (const f of [PROXY, ENGINE]) {
  if (!fs.existsSync(f)) {
    console.error(`找不到文件: ${f}`);
    process.exit(1);
  }
}

// ① 从 ActivityManagerProxy 抽「可注入回调字段」：var name: (...)? = null
const proxySrc = fs.readFileSync(PROXY, 'utf8');
const injectable = [];
{
  const re = /^\s*var\s+(\w+)\s*:\s*\([^)]*\)\s*->\s*[^=\n]+\?\s*=\s*null\s*$/gm;
  let m;
  while ((m = re.exec(proxySrc)) !== null) injectable.push(m[1]);
}

// ② 从 VirtualEngine 抽「实际赋值」：
//    既支持直接 `ActivityManagerProxy.activeInstance?.name =`，
//    也支持先落到局部变量再赋值（本项目用了 `val amProxy = ActivityManagerProxy.activeInstance`）。
const engineSrc = fs.readFileSync(ENGINE, 'utf8');
const assigned = new Set();
{
  // 先收集所有"指向活跃 proxy 的局部变量名"
  const aliases = new Set(['ActivityManagerProxy.activeInstance']);
  {
    const re = /val\s+(\w+)\s*=\s*ActivityManagerProxy\.activeInstance\b/g;
    let m;
    while ((m = re.exec(engineSrc)) !== null) aliases.add(m[1]);
  }
  // 再匹配 `别名?.name =`
  for (const alias of aliases) {
    const esc = alias.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const re = new RegExp(`${esc}\\?\\.(\\w+)\\s*=`, 'g');
    let m;
    while ((m = re.exec(engineSrc)) !== null) assigned.add(m[1]);
  }
}

const missing = injectable.filter((n) => !assigned.has(n));
const phantom = [...assigned].filter((n) => !injectable.includes(n));

console.log(`ActivityManagerProxy 可注入回调: ${injectable.length} 个`);
for (const n of injectable) {
  console.log(`  ${missing.includes(n) ? '✗' : '✓'} ${n}`);
}
console.log(`VirtualEngine 实际赋值: ${assigned.size} 个`);

if (phantom.length) {
  console.log('');
  console.log('✗ 以下赋值在 ActivityManagerProxy 里找不到对应字段（拼错？）:');
  for (const n of phantom) console.log(`  ${n}`);
}

if (missing.length === 0 && phantom.length === 0) {
  console.log('');
  console.log(`✓ 注入点全部已挂（${injectable.length} 个）`);
  process.exit(0);
}

console.log('');
if (missing.length) {
  console.log('✗ 以下回调声明了但 VirtualEngine 从未赋值 —— 注入会静默失效:');
  for (const n of missing) console.log(`  ${n}`);
}
process.exit(1);
