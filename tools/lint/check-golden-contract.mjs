#!/usr/bin/env node
// golden 契约检查：读**入库的** golden 文件，断言 A 类契约存在。
//
// 设计原则（2026-12-10 用户明确）：
//   **"存在不同也可能是改进，因此不能轻易断言失败。"**
//   所以分三档，而不是简单 diff：
//
//   1. **缺失**（契约行找不到）           → **失败**（真回归）
//   2. **内容变化**（同一契约的关键字段变了） → **警告 + 打印 diff**，退出码仍 0
//   3. **数量变化**（同一契约出现次数变了）   → **警告**，不失败
//
// 用法：
//   node tools/lint/check-golden-contract.mjs [golden 文件] [--strict]
//     --strict 把"内容变化"也当失败（仅在人工确认过"这次变化不是改进"时用）
//
// 为什么读入库文件而不是每次真机采：CI 没有设备。采集在本地做（tools/golden/collect-device-golden.mjs），
// 产物 `docs/现状/golden/<sha>.txt` 入库，这里只校验"契约还在不在、关键字段有没有变"。

import fs from 'node:fs';
import path from 'node:path';

const argv = process.argv.slice(2);
const strict = argv.includes('--strict');
const fileArg = argv.find((a) => !a.startsWith('--'));

/**
 * 默认基线：`docs/现状/golden/` 下**按文件名排序最后一份**（即最新 sha 的采集）。
 * 这样每轮重采后不用手改这里的路径；想比旧基线时显式传路径即可。
 */
function pickLatestGolden() {
  const dir = 'docs/现状/golden';
  try {
    const names = fs
      .readdirSync(dir)
      .filter((n) => /^baseline-.+\.txt$/.test(n))
      .sort();
    if (names.length) return path.join(dir, names[names.length - 1]);
  } catch {
    /* 目录不存在 */
  }
  return null;
}

const goldenPath = fileArg || pickLatestGolden();

if (!goldenPath) {
  console.error('找不到 golden 文件：docs/现状/golden/ 下没有 baseline-*.txt');
  console.error('提示：真机采集用 node tools/golden/collect-device-golden.mjs --out <path>');
  process.exit(1);
}

const lines = fs.readFileSync(goldenPath, 'utf8').split('\n');

/**
 * A 类契约：每条包含
 *   id        标识
 *   pattern   匹配用的正则（对归一化后的行）
 *   fields    必须出现的关键字段（字符串包含判断，比正则更抗格式微调）
 */
const CONTRACTS = [
  {
    id: 'hook.bind-begin',
    pattern: /hook bind-begin proxy=true/,
    fields: ['proxy=true'],
    why: '注入时 activeInstance 必须已就绪',
  },
  {
    id: 'hook.bind-stubAllocator',
    pattern: /hook bind stubAllocator=true/,
    fields: ['stubAllocator=true'],
    why: 'fold-retry 的替代 stub 分配器必须挂上',
  },
  {
    id: 'hook.bind-onGuestStarted',
    pattern: /hook bind onGuestStarted=true/,
    fields: ['onGuestStarted=true'],
    why: '跨 guest 成功后的回调必须挂上（§17.11：曾只挂在兜底路径上）',
  },
  {
    id: 'rewritten.cross-guest',
    pattern: /start REWRITTEN: ComponentInfo\{mark\.via\/mark\.via\.Shell\} -> .*P0\$Standard\d\d/,
    fields: ['resultTo=true', 'ntCleared=true', 'slot=0'],
    why: '跨 guest 改写的核心语义：目标 stub、resultTo 保留、slot 归属',
  },
  {
    id: 'rewritten.result-code0',
    pattern: /start RESULT code=0 rewritten->/,
    fields: ['code=0'],
    why: '改写路径启动成功',
  },
  {
    id: 'not-rewritten.self-start',
    pattern: /start seen, not rewritten: cmp=.*P1\$Standard\d\d/,
    fields: ['resultTo=false'],
    why: '容器自身启动不走改写（与跨 guest 路径区分）',
  },
  {
    id: 'guest-start-result',
    pattern: /hook guest-start-result result=0 .*cb=true/,
    fields: ['proxy=true', 'cb=true'],
    why: '主路径确实调到了回调（§17.11 的回归守卫）',
  },
  {
    id: 'guest-started',
    pattern: /hook guest-started stub=.*P\d\$Standard\d\d/,
    fields: ['stub='],
    why: '回调体真的执行了（双写修复前在 guest 进程不可见）',
  },
  {
    id: 'adopt-scan',
    pattern: /hook adopt-scan orphans=\[/,
    fields: ['pm='],
    why: '收养前能列出每个孤儿的 processManager 记录（§17.6 的关键观测）',
  },
  {
    id: 'adopted-orphan',
    pattern: /hook adopted orphan slot=\d+ instance=\S+ stub=\S+/,
    fields: ['slot=', 'instance=', 'stub='],
    why: '有 task 的孤儿能被收养',
  },
  {
    id: 'task.shared-note',
    pattern: /note=shared: task built by \S+, top is \S+/,
    fields: ['task built by', 'top is'],
    why: '三维归属：task 归属与栈顶归属不同且都被记录',
  },
  {
    id: 'reconcile.clean',
    pattern: /manual-reconcile reclaimed=\d+/,
    fields: ['reclaimed='],
    why: '回收计数可见（值允许变化：不同也可能是改进）',
  },
];

const results = [];
for (const c of CONTRACTS) {
  const hits = lines.filter((l) => c.pattern.test(l));
  if (hits.length === 0) {
    results.push({ ...c, status: 'MISSING', hits });
    continue;
  }
  const missingFields = [];
  for (const f of c.fields) {
    if (!hits.some((h) => h.includes(f))) missingFields.push(f);
  }
  results.push({
    ...c,
    status: missingFields.length ? 'CHANGED' : 'OK',
    hits,
    missingFields,
  });
}

const missing = results.filter((r) => r.status === 'MISSING');
const changed = results.filter((r) => r.status === 'CHANGED');
const ok = results.filter((r) => r.status === 'OK');

console.log(`golden: ${goldenPath}（${lines.length} 行）`);
console.log(`契约: ${CONTRACTS.length} 条 → OK ${ok.length} / CHANGED ${changed.length} / MISSING ${missing.length}`);
console.log('');

for (const r of ok) {
  console.log(`  ✓ ${r.id}  (${r.hits.length} 处)`);
}

if (changed.length) {
  console.log('');
  console.log('⚠ 以下契约**还在，但关键字段变了** —— 可能是改进，也可能是回归，需人工判断：');
  for (const r of changed) {
    console.log(`  ⚠ ${r.id}  缺字段: ${r.missingFields.join(', ')}`);
    console.log(`     原因: ${r.why}`);
    console.log(`     期望包含: ${r.fields.join(' / ')}`);
    for (const h of r.hits.slice(0, 3)) console.log(`     实际: ${h.trim().slice(0, 160)}`);
  }
}

if (missing.length) {
  console.log('');
  console.log('✗ 以下契约**整条找不到**（真回归）：');
  for (const r of missing) {
    console.log(`  ✗ ${r.id}`);
    console.log(`     原因: ${r.why}`);
    console.log(`     正则: ${r.pattern}`);
  }
}

console.log('');
if (missing.length) {
  console.error(`✗ ${missing.length} 条契约缺失`);
  process.exit(1);
}
if (changed.length && strict) {
  console.error(`✗ ${changed.length} 条契约字段变化（--strict 下视为失败）`);
  process.exit(1);
}
if (changed.length) {
  console.log(`✓ 契约完整（${changed.length} 条字段有变化，已列出供人工判断；未按失败处理）`);
} else {
  console.log('✓ 全部契约通过');
}
