#!/usr/bin/env node
// 模块依赖 + 体积报告（零外部依赖）。
//
// 用途：把「依赖方向 / 代码体积」从"凭印象"变成可断言的数据。
// 判据分三层：
//   1. 模块间 project() 依赖（build.gradle.kts 声明的，能编译就会被拉进来）
//   2. 代码级 import 依赖（真实引用，比 gradle 声明更准）
//   3. 环（A→B→A）与"逆向边"（低层依赖高层）
//
// 用法：node tools/metrics/module-deps.mjs --repo _ref/ShitJumpingVM [--json out.json]
// 退出码：0 = 无环且无逆向边；1 = 有环或逆向边（CI 用这个）

import fs from 'node:fs';
import path from 'node:path';

const argv = process.argv.slice(2);
const repoArg = argv.indexOf('--repo');
const repo = repoArg >= 0 ? argv[repoArg + 1] : '_ref/ShitJumpingVM';
const jsonArg = argv.indexOf('--json');
const jsonOut = jsonArg >= 0 ? argv[jsonArg + 1] : null;
const baselineArg = argv.indexOf('--baseline');
const baselinePath = baselineArg >= 0 ? argv[baselineArg + 1] : null;
const writeBaselineArg = argv.indexOf('--write-baseline');
const writeBaselinePath = writeBaselineArg >= 0 ? argv[writeBaselineArg + 1] : null;
/** 体积增长阈值（%）：超过就提示，不失败（report only）。 */
const SIZE_WARN_PCT = 5;

if (!fs.existsSync(repo)) {
  console.error(`仓库不存在: ${repo}`);
  process.exit(2);
}

/** 层级：数字越小越底层，只允许"高层 → 低层"的依赖。 */
const LAYER = {
  'core:model': 0,
  'core:common': 0,
  'core:designsystem': 0,
  'core:apk': 1,
  'core:sandbox': 1,
  'core:hook': 1,
  'core:framework': 1,
  'core:systemserviceproxy': 2,
  'core:binder': 3,
  'core:virtualization': 4,
  'feature:launcher': 5,
  'feature:appmanager': 5,
  'feature:settings': 5,
  'feature:filemanager': 5,
  app: 6,
};

const moduleDirOf = (name) => name.replace(':', '/');

/** 枚举模块：settings.gradle.kts 里 include(":x:y") 的形状，兜底用目录扫描。 */
function discoverModules() {
  const settingsPath = path.join(repo, 'settings.gradle.kts');
  const mods = new Set();
  if (fs.existsSync(settingsPath)) {
    const txt = fs.readFileSync(settingsPath, 'utf8');
    for (const m of txt.matchAll(/include\s*\(\s*"([^"]+)"\s*\)/g)) {
      mods.add(m[1].replace(/^:/, ''));
    }
  }
  // 兜底：core/* 与 feature/*
  for (const root of ['core', 'feature']) {
    const dir = path.join(repo, root);
    if (!fs.existsSync(dir)) continue;
    for (const sub of fs.readdirSync(dir)) {
      if (fs.existsSync(path.join(dir, sub, 'build.gradle.kts'))) mods.add(`${root}:${sub}`);
    }
  }
  if (fs.existsSync(path.join(repo, 'app', 'build.gradle.kts'))) mods.add('app');
  return [...mods].sort();
}

/** 1) build.gradle.kts 里声明的 project 依赖。 */
function declaredDeps(mod) {
  const file = path.join(repo, moduleDirOf(mod), 'build.gradle.kts');
  const deps = new Set();
  if (!fs.existsSync(file)) return deps;
  const txt = fs.readFileSync(file, 'utf8');
  for (const m of txt.matchAll(/project\s*\(\s*(?:path\s*=\s*)?"([^"]+)"\s*\)/g)) {
    deps.add(m[1].replace(/^:/, ''));
  }
  return deps;
}

/** 模块 → 该模块的 Kotlin 源码根（main 与 test 分开）。 */
function ktFiles(dir) {
  const out = [];
  const walk = (d) => {
    if (!fs.existsSync(d)) return;
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) walk(p);
      else if (e.name.endsWith('.kt') || e.name.endsWith('.java')) out.push(p);
    }
  };
  walk(dir);
  return out;
}

/** 2) 代码级 import 依赖：`import com.nextvm.core.<mod>...` / `import com.nextvm.app...`。 */
function codeDeps(mod) {
  const srcRoot = path.join(repo, moduleDirOf(mod), 'src', 'main');
  const deps = new Map(); // dep -> 次数
  for (const f of ktFiles(srcRoot)) {
    const txt = fs.readFileSync(f, 'utf8');
    for (const m of txt.matchAll(/^\s*import\s+com\.nextvm\.(core\.([a-z]+)|feature\.([a-z]+)|app)\b/gm)) {
      const dep = m[2] ? `core:${m[2]}` : m[3] ? `feature:${m[3]}` : 'app';
      if (dep === mod) continue;
      deps.set(dep, (deps.get(dep) || 0) + 1);
    }
  }
  return deps;
}

/** 3) 生产代码行数（物理行，排除测试与构建脚本）。 */
function lineCount(mod) {
  let total = 0;
  for (const f of ktFiles(path.join(repo, moduleDirOf(mod), 'src', 'main'))) {
    total += fs.readFileSync(f, 'utf8').split('\n').length;
  }
  return total;
}

const modules = discoverModules();
const declared = new Map();
const code = new Map();
const size = new Map();
for (const m of modules) {
  declared.set(m, declaredDeps(m));
  code.set(m, codeDeps(m));
  size.set(m, lineCount(m));
}

// ---- 环检测（只看代码级依赖，跨 test 不算） ----
function findCycles(graph) {
  const cycles = [];
  const state = new Map(); // 0=未访问 1=栈中 2=完成
  const stack = [];
  const visit = (n) => {
    state.set(n, 1);
    stack.push(n);
    for (const next of graph.get(n) || []) {
      if (!graph.has(next)) continue;
      const s = state.get(next) || 0;
      if (s === 1) {
        const i = stack.indexOf(next);
        cycles.push([...stack.slice(i), next]);
      } else if (s === 0) visit(next);
    }
    stack.pop();
    state.set(n, 2);
  };
  for (const n of graph.keys()) if ((state.get(n) || 0) === 0) visit(n);
  return cycles;
}

const cycles = findCycles(code);

// ---- 逆向边：高层依赖低层之外的层，或同层互相依赖 ----
const reverse = [];
for (const [mod, deps] of code) {
  const myLayer = LAYER[mod];
  for (const [dep, cnt] of deps) {
    const depLayer = LAYER[dep];
    if (myLayer === undefined || depLayer === undefined) continue;
    if (depLayer >= myLayer) reverse.push({ from: mod, to: dep, count: cnt, fromLayer: myLayer, toLayer: depLayer });
  }
}

// ---- 输出 ----
console.log(`仓库: ${repo}`);
console.log(`模块: ${modules.length} 个\n`);

console.log('== 生产代码行数（物理行，src/main）==');
const bySize = [...size.entries()].sort((a, b) => b[1] - a[1]);
for (const [m, n] of bySize) console.log(`  ${String(n).padStart(7)}  ${m}`);
console.log(`  ${String(bySize.reduce((s, [, n]) => s + n, 0)).padStart(7)}  TOTAL\n`);

console.log('== 代码级依赖（import 次数；→ 表示依赖）==');
for (const m of modules) {
  const deps = [...code.get(m).entries()].sort((a, b) => b[1] - a[1]);
  if (!deps.length) continue;
  console.log(`  ${m}  →  ${deps.map(([d, c]) => `${d}(${c})`).join(', ')}`);
}
console.log('');

console.log('== gradle 声明依赖 ==');
for (const m of modules) {
  const d = [...declared.get(m)];
  if (d.length) console.log(`  ${m}  →  ${d.join(', ')}`);
}
console.log('');

console.log(`== 环检测 ==  ${cycles.length ? `发现 ${cycles.length} 个环` : '无环 ✓'}`);
for (const c of cycles) console.log(`  ✗ ${c.join(' → ')}`);
console.log('');

console.log(`== 逆向边（依赖同层或更高层）==  ${reverse.length ? `${reverse.length} 条` : '无 ✓'}`);
for (const r of reverse.sort((a, b) => b.count - a.count)) {
  console.log(`  ${r.from}(L${r.fromLayer}) → ${r.to}(L${r.toLayer})  ×${r.count}`);
}
console.log('');

// ---- 体积基线对比（回答"增长方向"） ----

/**
 * 模块改名映射（旧名 → 现名）。基线 tsv 里仍是旧名时按此翻译，避免把一次改名读成
 * "删掉一个模块 + 新增一个模块"。**只加不改**：旧名保留，新名指向它。
 * 加新条目时同时更新 docs/现状/质量/现状-重复实现与双重真相-20261212.md 的改名台账。
 */
const MODULE_RENAMES = {
  'core:services': 'core:systemserviceproxy',
};

/** 旧名 → 现名（无映射时原样返回）。 */
function canonicalModule(name) {
  return MODULE_RENAMES[name] ?? name;
}

/** 现名 → 它从哪个旧名改来（用于输出标注）。 */
function renameSource(name) {
  for (const [oldName, newName] of Object.entries(MODULE_RENAMES)) {
    if (newName === name) return oldName;
  }
  return null;
}

function readBaseline(file) {
  const map = new Map();
  if (!fs.existsSync(file)) return map;
  for (const line of fs.readFileSync(file, 'utf8').split('\n')) {
    if (!line.trim() || line.startsWith('#')) continue;
    const [m, n] = line.split('\t');
    if (m && n) {
      const key = canonicalModule(m.trim());
      map.set(key, (map.get(key) ?? 0) + parseInt(n, 10));
    }
  }
  return map;
}

if (writeBaselinePath) {
  const rows = ['# 模块\t生产行数（src/main 物理行；由 tools/metrics/module-deps.mjs --write-baseline 生成）'];
  for (const [m, n] of bySize) rows.push(`${m}\t${n}`);
  fs.writeFileSync(writeBaselinePath, rows.join('\n') + '\n');
  console.log(`体积基线已写入: ${writeBaselinePath}`);
}

if (baselinePath) {
  const base = readBaseline(baselinePath);
  if (!base.size) {
    console.log(`体积基线对比: ${baselinePath} 不存在或为空（首次可用 --write-baseline 生成）`);
  } else {
    const CHANGED = [];
    for (const [m, n] of bySize) {
      const old = base.get(m);
      if (old === undefined) {
        CHANGED.push({ mod: m, old: 0, now: n, delta: n, pct: 100, isNew: true });
        continue;
      }
      const delta = n - old;
      if (delta === 0) continue;
      const pct = old ? Math.round((delta / old) * 1000) / 10 : 100;
      CHANGED.push({ mod: m, old, now: n, delta, pct, isNew: false });
    }
    for (const m of base.keys()) {
      if (!bySize.some(([mod]) => mod === m)) CHANGED.push({ mod: m, old: base.get(m), now: 0, delta: -base.get(m), pct: -100, isNew: false });
    }
    const totalNow = bySize.reduce((s, [, n]) => s + n, 0);
    const totalOld = [...base.values()].reduce((s, n) => s + n, 0);
    console.log(`== 体积变化（基线 ${baselinePath}）==  ${totalOld} → ${totalNow} (${totalNow - totalOld >= 0 ? '+' : ''}${totalNow - totalOld})`);
    if (!CHANGED.length) {
      console.log('  与基线完全一致');
    } else {
      for (const c of CHANGED.sort((a, b) => Math.abs(b.delta) - Math.abs(a.delta))) {
        const flag = Math.abs(c.pct) >= SIZE_WARN_PCT ? ' ⚠' : '';
        const renamedFrom = renameSource(c.mod);
        const tag = c.isNew ? ' [新模块]' : renamedFrom ? ` [改名自 ${renamedFrom}]` : '';
        console.log(`  ${c.mod.padEnd(22)} ${String(c.old).padStart(7)} → ${String(c.now).padStart(7)}  ${c.delta >= 0 ? '+' : ''}${c.delta} (${c.pct >= 0 ? '+' : ''}${c.pct}%)${tag}${flag}`);
      }
      const growing = CHANGED.filter((c) => c.pct >= SIZE_WARN_PCT);
      if (growing.length) {
        console.log(`\n  ⚠ ${growing.length} 个模块增长 ≥${SIZE_WARN_PCT}%（report only；确认是有意为之就 --write-baseline 更新基线）`);
      }
    }
    console.log('');
  }
}

if (jsonOut) {
  fs.writeFileSync(
    jsonOut,
    JSON.stringify(
      {
        repo,
        modules: modules.map((m) => ({
          module: m,
          lines: size.get(m),
          declared: [...declared.get(m)],
          code: Object.fromEntries(code.get(m)),
        })),
        cycles,
        reverse,
      },
      null,
      2,
    ),
  );
  console.log(`\nJSON → ${jsonOut}`);
}

process.exit(cycles.length || reverse.length ? 1 : 0);
