#!/usr/bin/env node
// import 方向与数量检查（自底向上）。
//
// 用户判据：
//   ① **数量**：一个非核心文件带"极长 import"不正常 —— 说明它把太多具体类型拉进来，
//      应该引入**包/门面**而不是逐个具体文件。
//   ② **方向**：低层模块不得 import 高层模块（L0 model/common → L1 apk/sandbox/hook/framework
//      → L2 systemserviceproxy → L3 binder → L4 virtualization → L5 feature → L6 app）。
//   ③ **只统计项目内 import**（`com.nextvm.*`）—— `android.*` / `androidx.*` / `kotlin*` /
//      `java.*` / 第三方库一律**排除**（它们是系统/平台契约，长是正常的）。
//
// 用法：
//   node tools/metrics/import-surface.mjs --repo _ref/ShitJumpingVM [--max 40] [--top 20]
//   node tools/metrics/import-surface.mjs --repo _ref/ShitJumpingVM --strict   # 超阈值即失败

import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, basename } from 'node:path';

const argv = process.argv.slice(2);
const arg = (n, d) => { const i = argv.indexOf(n); return i >= 0 ? argv[i + 1] : d; };
const repo = arg('--repo', '_ref/ShitJumpingVM');
const maxImports = parseInt(arg('--max', '40'), 10);
const topN = parseInt(arg('--top', '20'), 10);
const strict = argv.includes('--strict');

// 层表（数字越小越底层）。模块名前缀 → 层号。
const LAYERS = [
  [/^core:(model|common|designsystem)$/, 0],
  [/^core:(apk|sandbox|hook|framework)$/, 1],
  [/^core:systemserviceproxy$/, 2],
  [/^core:binder$/, 3],
  [/^core:virtualization$/, 4],
  [/^feature:/, 5],
  [/^app$/, 6],
];
const layerOf = (mod) => {
  for (const [re, lv] of LAYERS) if (re.test(mod)) return lv;
  return -1;
};

// 收集文件 + 所属模块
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

/** 从路径推断模块（core/virtualization/... → core:virtualization）。 */
function moduleOf(path) {
  const rel = relative(repo, path).replace(/\\/g, '/').split('/');
  if (rel[0] === 'core') return `core:${rel[1]}`;
  if (rel[0] === 'feature') return `feature:${rel[1]}`;
  return rel[0];
}

const rows = [];
const violations = [];

for (const f of files) {
  const text = readFileSync(f, 'utf8');
  const imports = [...text.matchAll(/^import\s+([\w.]+)/gm)].map((m) => m[1]);
  const projectImports = imports.filter((i) => i.startsWith('com.nextvm.'));
  const mod = moduleOf(f);
  const myLayer = layerOf(mod);

  // 方向：项目内 import 的模块层号 > 自己的层号 ⇒ 逆向依赖
  for (const imp of projectImports) {
    // com.nextvm.core.virtualization.… → core:virtualization
    const m = imp.match(/^com\.nextvm\.core\.(\w+)/);
    let target = null;
    if (m) target = `core:${m[1]}`;
    else if (imp.startsWith('com.nextvm.app')) target = 'app';
    else if (imp.startsWith('com.nextvm.feature')) target = 'feature';
    if (!target) continue;
    const tl = layerOf(target);
    if (tl > myLayer && myLayer >= 0 && tl >= 0) {
      violations.push({ file: relative(repo, f), from: mod, to: target, imp });
    }
  }

  rows.push({
    file: relative(repo, f),
    name: basename(f),
    module: mod,
    totalImports: imports.length,
    projectImports: projectImports.length,
  });
}

rows.sort((a, b) => b.projectImports - a.projectImports);

console.log(`仓库: ${repo}；扫描 ${files.length} 个 .kt`);
console.log(`判据: 只统计 com.nextvm.*（排除 android/androidx/kotlin/java/第三方）；阈值 ${maxImports}\n`);

console.log(`== 项目内 import 最多的文件（Top ${topN}）==`);
console.log('  项目内  总 import  文件');
for (const r of rows.slice(0, topN)) {
  const flag = r.projectImports > maxImports ? ' ⚠' : '';
  console.log(`${String(r.projectImports).padStart(6)} ${String(r.totalImports).padStart(9)}  ${r.file}${flag}`);
}

const over = rows.filter((r) => r.projectImports > maxImports);
console.log(`\n⚠ 超过阈值（${maxImports} 个项目内 import）：${over.length} 个文件`);
for (const r of over) {
  console.log(`  ${r.projectImports}  ${r.file}  —— 应引入包/门面，而不是逐个具体类`);
}

console.log(`\n== 方向违规（低层 import 高层）：${violations.length} 处 ==`);
const byPair = new Map();
for (const v of violations) {
  const k = `${v.from} → ${v.to}`;
  byPair.set(k, (byPair.get(k) || 0) + 1);
}
for (const [k, n] of [...byPair].sort((a, b) => b[1] - a[1])) {
  console.log(`  ${String(n).padStart(3)} 处  ${k}`);
}
if (violations.length) {
  console.log('  例：');
  for (const v of violations.slice(0, 5)) console.log(`    ${v.file}: import ${v.imp}`);
}

if (strict && (over.length || violations.length)) process.exit(1);
