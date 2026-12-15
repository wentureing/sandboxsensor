// 校验"双份/三份常量表"的子集关系（防"配置了但不生效"这类静默失效）。
//
// 背景：缺陷 #18 —— kLoadMonitorRules 放行了 libdl.__loader_android_dlopen_ext，
// 但 g_hook_entries 没有该符号 => strcmp 永不匹配 => M2 白放行、applied 恒 0、无报错。
// 详见 docs/输出/调研/评估-双份常量表的同类缺陷排查.md
//
// 检查三条：
//   1) kLoadMonitorRules(C++) 的每个符号  ∈ g_hook_entries(C++) 的符号集
//   2) LibAllowDefaults.SYM_ALLOW(Kotlin) 的每个符号 ∈ g_hook_entries
//   3) LibAllowDefaults.LOAD_MONITOR(Kotlin) 的每条 (lib, sym) ⊆ kLoadMonitorRules(C++)
//
// 用法：node tools/lint/check-hook-tables.mjs [--repo _ref/ShitJumpingVM]
// 退出码 0 = 通过。

import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
const getArg = (name, def) => {
  const i = args.indexOf(name);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
};
const ROOT = process.cwd();
const REPO = path.resolve(ROOT, getArg('--repo', '_ref/ShitJumpingVM'));

const HOOK_CPP = path.join(REPO, 'core/hook/src/main/cpp/native-hook.cpp');
// 2026-12-15：目录化 T4 把 g_hook_entries 搬到了 install/plt_install.cpp；按目录结构跟着找
const HOOK_HOSTS = [
  HOOK_CPP,
  path.join(REPO, 'core/hook/src/main/cpp/install/plt_install.cpp'),
  path.join(REPO, 'core/hook/src/main/cpp/install/late_patch.cpp'),
];
const FILTER_CPP = path.join(REPO, 'core/hook/src/main/cpp/core/lib/lib_filter.cpp');
const ALLOW_KT = path.join(REPO, 'core/hook/src/main/java/com/nextvm/core/hook/LibAllowDefaults.kt');

for (const f of [...HOOK_HOSTS, FILTER_CPP, ALLOW_KT]) {
  if (!fs.existsSync(f)) {
    console.error(`✗ 找不到文件：${path.relative(ROOT, f)}`);
    process.exit(2);
  }
}

const hookSrc = HOOK_HOSTS.map((f) => fs.readFileSync(f, 'utf8')).join('\n');
const filterSrc = fs.readFileSync(FILTER_CPP, 'utf8');
const allowSrc = fs.readFileSync(ALLOW_KT, 'utf8');

// ---------- 1) g_hook_entries 的符号集 ----------
// 形如：{"open",                  (void*)hooked_open,               (void**)&real_open},
function parseHookSymbols(src) {
  const start = src.indexOf('g_hook_entries');
  if (start < 0) throw new Error('native-hook.cpp 里找不到 g_hook_entries');
  // 取该数组定义后的 400 行内 {( "sym", ...)} 形式
  const seg = src.slice(start, start + 40000);
  const out = new Set();
  const re = /\{\s*"([A-Za-z_][A-Za-z0-9_]*)"\s*,\s*\(void\*\)/g;
  let m;
  while ((m = re.exec(seg)) !== null) out.add(m[1]);
  return out;
}

// ---------- 2) kLoadMonitorRules 的 (lib, sym) 列表 ----------
function parseMonitorRules(src) {
  const i = src.indexOf('kLoadMonitorRules');
  if (i < 0) throw new Error('lib_filter.cpp 里找不到 kLoadMonitorRules');
  const seg = src.slice(i, i + 1200);
  const out = [];
  const re = /\{\s*"([^"]+)"\s*,\s*"([^"]+)"\s*\}/g;
  let m;
  while ((m = re.exec(seg)) !== null) out.push({ lib: m[1], sym: m[2] });
  return out;
}

// ---------- 3) Kotlin 侧 ----------
function parseSymAllow(src) {
  const i = src.indexOf('SYM_ALLOW');
  if (i < 0) throw new Error('LibAllowDefaults.kt 里找不到 SYM_ALLOW');
  const seg = src.slice(i, i + 400);
  const listMatch = seg.match(/listOf\(([^)]*)\)/);
  if (!listMatch) return [];
  return [...listMatch[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
}

function parseLoadMonitor(src) {
  const i = src.indexOf('LOAD_MONITOR');
  if (i < 0) throw new Error('LibAllowDefaults.kt 里找不到 LOAD_MONITOR');
  const seg = src.slice(i, i + 600);
  const listMatch = seg.match(/listOf\(([\s\S]*?)\n\s*\)/);
  if (!listMatch) return [];
  const out = [];
  for (const m of listMatch[1].matchAll(/"([^"]+)"\s*to\s*"([^"]+)"/g)) {
    out.push({ lib: m[1], sym: m[2] });
  }
  return out;
}

const hookSymbols = parseHookSymbols(hookSrc);
const monitorRules = parseMonitorRules(filterSrc);
const symAllow = parseSymAllow(allowSrc);
const loadMonitor = parseLoadMonitor(allowSrc);

console.log(`g_hook_entries 符号：${hookSymbols.size} 个`);
console.log(`kLoadMonitorRules：${monitorRules.length} 条`);
console.log(`Kotlin SYM_ALLOW：${symAllow.length} 个`);
console.log(`Kotlin LOAD_MONITOR：${loadMonitor.length} 条`);

const failures = [];

// 检查 1：规则表符号必须在 hook 表里
for (const r of monitorRules) {
  if (!hookSymbols.has(r.sym)) {
    failures.push(
      `kLoadMonitorRules 放行了 ${r.lib}/${r.sym}，但 g_hook_entries 没有 "${r.sym}"` +
        ` => 该规则永远不会生效（applied 不增长、无报错）`,
    );
  }
}

// 检查 2：SYM_ALLOW 符号必须在 hook 表里
for (const s of symAllow) {
  if (!hookSymbols.has(s)) {
    failures.push(`LibAllowDefaults.SYM_ALLOW 含 "${s}"，但 g_hook_entries 没有 => G3 白名单静默失效`);
  }
}

// 检查 3：Kotlin LOAD_MONITOR 必须与 C++ 规则表一致（同信息不能两处不一致）
const ruleKey = new Set(monitorRules.map((r) => `${r.lib}|${r.sym}`));
const ktKey = new Set(loadMonitor.map((r) => `${r.lib}|${r.sym}`));
for (const k of ktKey) {
  if (!ruleKey.has(k)) {
    const [lib, sym] = k.split('|');
    failures.push(
      `Kotlin LOAD_MONITOR 含 ${lib}/${sym}，但 C++ kLoadMonitorRules 没有` +
        ` => 开关是开的、规则却不存在（最隐蔽的静默失效）`,
    );
  }
}
for (const k of ruleKey) {
  if (!ktKey.has(k)) {
    const [lib, sym] = k.split('|');
    failures.push(
      `C++ kLoadMonitorRules 含 ${lib}/${sym}，但 Kotlin LOAD_MONITOR 没有` +
        ` => 两边不同步（Kotlin 侧删了但 C++ 还在跑）`,
    );
  }
}

if (failures.length > 0) {
  console.error('\n✗ 常量表不一致：');
  for (const f of failures) console.error(`  - ${f}`);
  console.error('\n修法：让 C++ 的 g_hook_entries / kLoadMonitorRules 与 Kotlin 的 SYM_ALLOW / LOAD_MONITOR 互相对齐。');
  process.exit(1);
}

console.log('\n✓ 常量表一致：规则表符号都在 hook 表里，Kotlin 与 C++ 的加载监视规则相同');
process.exit(0);
