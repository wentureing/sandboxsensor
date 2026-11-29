/**
 * 检查诊断日志的写入根**不得落在 guest 数据目录**。
 *
 * 为什么需要：guest 数据目录（Android/data/<guest>/、virtual/data/<instance>/）会被路径规则翻译，
 * 诊断日志写进去会在 openDiag/G3 开启时被翻译到不存在的路径（ENOENT），导致日志静默丢失。
 *
 * **不禁止 vsandbox**：若将来把诊断日志放进共享存储，只要该前缀登记进 [诊断路径] 即可。
 * 说明见 docs/输出/变更/20261128-分层开关与日志配置计划.md §4.3
 */
import fs from 'node:fs';
import path from 'node:path';

const ROOTS = process.argv.slice(2);
const targets = ROOTS.length ? ROOTS : ['_ref/ShitJumpingVM/core', '_ref/ShitJumpingVM/app'];

/** 诊断写入相关文件（出现 getExternalFilesDir 即需人工确认用途）。 */
const DIAG_FILES = [
  'DiagFiles.kt', 'DebugTrace.kt', 'FileSink.kt', 'DiagChannel.kt',
  'DiagnosticsHolder.kt', 'GuestBreadcrumb.kt', 'WebViewWatchdog.kt',
];

/** 允许出现在诊断文件里的路径来源（这些都是 /data 下，不会被规则翻译）。 */
const ALLOWED = [
  'getFilesDir', 'getCacheDir', 'filesDir', 'cacheDir', 'instanceDir', 'sandboxDataDir', 'appDir',
];

/** 危险来源：会带出共享存储路径。 */
const DANGEROUS = ['getExternalFilesDir', 'getExternalCacheDir', 'Environment.getExternalStorage'];

function walk(dir, out = []) {
  let ents;
  try {
    ents = fs.readdirSync(dir, { withFileTypes: true });
  } catch {
    return out;
  }
  for (const e of ents) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) {
      if (e.name === 'build' || e.name === 'test') continue;
      walk(p, out);
    } else if (DIAG_FILES.includes(e.name)) {
      out.push(p);
    }
  }
  return out;
}

const problems = [];
let scanned = 0;
for (const root of targets) {
  for (const file of walk(root)) {
    scanned += 1;
    const src = fs.readFileSync(file, 'utf8');
    const lines = src.split('\n');
    lines.forEach((line, i) => {
      if (line.trim().startsWith('*') || line.trim().startsWith('//')) return; // 注释里提到不算
      for (const bad of DANGEROUS) {
        if (line.includes(bad)) {
          problems.push(`${file}:${i + 1} 诊断写入使用了 ${bad}（会被路径规则翻译）\n    ${line.trim()}`);
        }
      }
    });
  }
}

if (!scanned) {
  console.log('check-diag-paths: 未扫描到诊断文件（路径可能不对）');
  process.exit(0);
}

if (problems.length) {
  console.error(`✗ 诊断日志写入根存在问题（${problems.length} 处）：`);
  for (const p of problems) console.error('  ' + p);
  console.error('\n修法：诊断日志只能写 /data 下的目录（getFilesDir / instanceDir）。');
  console.error('若确实要放共享存储，必须把该前缀登记进 path_spoof.conf 的 [诊断路径]。');
  process.exit(1);
}

console.log(`✓ 诊断写入根检查通过（${scanned} 个文件，未使用共享存储路径）`);
