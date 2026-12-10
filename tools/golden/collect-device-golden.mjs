#!/usr/bin/env node
// 真机 golden 采集：固定场景 + 归一化，用于重构前后逐行对比。
//
// 用法：
//   node tools/golden/collect-device-golden.mjs --out docs/现状/golden/baseline-<sha>.txt
//   node tools/golden/collect-device-golden.mjs --dry    # 只打印不写文件
//
// 设计要点：
//   · **顺序固定**：RECONCILE -> LAUNCH -> LAUNCH_NEW -> ProbeX1Activity -> RECONCILE
//   · **只取该步新增的行**（先记 wc -l，动作后 tail -n +N），避免每步重复上一整段
//   · **不固定长 sleep**：每步等"该步的 golden 要素"出现（AGENTS.md：guest 启动上限 10s）
//   · **归一化**：taskId / pid / instanceId 时间戳 / seq / ts / token / flags 换占位符，
//     只留结构性事实（state / slot / affinity 归属 / result 码 / note）
//
// 受限沙箱注意：Node 不能用 `stdio: 'pipe'` 拿 adb 输出（spawnSync EPERM），
// 所以走"子进程写到临时文件再读"。

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const SERIAL = process.env.ADB_SERIAL || '10AFA8169Z0039G';
const PKG = 'com.nextvm.app';
const argv = process.argv.slice(2);
const dry = argv.includes('--dry');
const outIdx = argv.indexOf('--out');
const outPath = outIdx >= 0 ? argv[outIdx + 1] : null;
if (!dry && !outPath) {
  console.error('需要 --out <path> 或 --dry');
  process.exit(2);
}

// ---------------- adb 与等待 ----------------

function adbRaw(args) {
  const tmpOut = path.join(os.tmpdir(), `adb-golden-${process.pid}.out`);
  const tmpErr = tmpOut + '.err';
  const fdOut = fs.openSync(tmpOut, 'w');
  const fdErr = fs.openSync(tmpErr, 'w');
  let failed = null;
  try {
    execFileSync('adb', ['-s', SERIAL, ...args], {
      stdio: ['ignore', fdOut, fdErr],
      timeout: 120_000,
    });
  } catch (e) {
    // `am broadcast` 偶发返回 1（手动跑 exit=0），但输出仍然完整。
    // 采集只需要输出，不需要 exit code ⇒ 记下来但不抛，否则整个脚本中断。
    failed = e;
  } finally {
    fs.closeSync(fdOut);
    fs.closeSync(fdErr);
  }
  const out = fs.existsSync(tmpOut) ? fs.readFileSync(tmpOut, 'utf8') : '';
  const err = fs.existsSync(tmpErr) ? fs.readFileSync(tmpErr, 'utf8') : '';
  try {
    fs.unlinkSync(tmpOut);
    fs.unlinkSync(tmpErr);
  } catch {
    /* 忽略 */
  }
  if (failed && !out.trim() && !err.trim()) {
    process.stderr.write(`[adb] ${args.join(' ')} -> ${failed.message}\n`);
  }
  return out.trim();
}

const sh = (cmd) => adbRaw(['shell', cmd]);
const runAs = (cmd) => adbRaw(['shell', `run-as ${PKG} ${cmd}`]);

function sleepSync(ms) {
  const sab = new SharedArrayBuffer(4);
  Atomics.wait(new Int32Array(sab), 0, 0, ms);
}

const CHECKS = 'files/checks.log';
const TRACE = 'files/debug-trace.log';
const fileOf = (which) => (which === 'trace' ? TRACE : CHECKS);

function broadcast(action, extras = []) {
  const e = extras.map((x) => ` ${x}`).join('');
  return sh(`am broadcast -n ${PKG}/.CmdReceiver -a com.nextvm.cmd.${action}${e}`);
}

function waitFor(which, pattern, timeoutMs = 12_000) {
  const file = fileOf(which);
  const re = new RegExp(pattern);
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const txt = runAs(`cat ${file}`);
      if (txt.split('\n').some((l) => re.test(l))) return true;
    } catch {
      /* 文件暂不可读 */
    }
    sleepSync(500);
  }
  return false;
}

function lineCount(which) {
  try {
    // 必须 `sh -c` 包一层：`run-as pkg wc -l < file` 里的 `<` 会被**外层** shell 解释，
    // 相对路径以 `/` 为基准 ⇒ 报 can't open files/checks.log（实测）。
    const n = parseInt(runAs(`sh -c 'wc -l < ${fileOf(which)}'`).trim(), 10);
    return Number.isFinite(n) ? n : 0;
  } catch {
    return 0;
  }
}

function newLines(which, fromLine, pattern) {
  try {
    const txt = runAs(`tail -n +${fromLine + 1} ${fileOf(which)}`);
    const re = new RegExp(pattern);
    return txt
      .split('\n')
      .filter((l) => l.trim() && re.test(l));
  } catch {
    return [];
  }
}

// ---------------- 归一化 ----------------

/** 去掉 debug-trace 的 `[ts] [I] ` 前缀，压缩空白。 */
function stripTracePrefix(line) {
  return line
    .replace(/^\[\d+\]\s+\[[A-Z]\]\s+/, '')
    .replace(/\s+/g, ' ')
    .trim();
}

const RULES = [
  [/\btaskId=(\d+)/g, 'taskId=<N>'],
  [/\bpid=(\d+)/g, 'pid=<P>'],
  [/instance=([A-Za-z0-9_.]+)_(\d{10,})/g, 'instance=$1_<TS>'],
  [/([A-Za-z0-9_.]+)_(\d{13})\b/g, '$1_<TS>'],
  [/\bseq=(\d+)/g, 'seq=<S>'],
  [/\bts=(\d+)/g, 'ts=<S>'],
  [/\btoken=X3-\d+-\d+/g, 'token=X3-<S>'],
  [/\btokenIn=X3-\d+-\d+/g, 'tokenIn=X3-<S>'],
  [/\becho=X3-\d+-\d+/g, 'echo=X3-<S>'],
  [/flags=0x[0-9a-f]+/g, 'flags=0x<F>'],
];

function normalize(line) {
  let s = stripTracePrefix(line);
  for (const [re, rep] of RULES) s = s.replace(re, rep);
  return s;
}

// ---------------- 场景 ----------------

const steps = [];
function record(step, lines) {
  for (const l of lines) steps.push(`[${step}] ${normalize(l)}`);
}

/** 记行号 → 动作 → 等要素。返回动作前的行号，供 newLines 用。 */
function step(action, waitWhich, waitPattern) {
  const c0 = lineCount('checks');
  const t0 = lineCount('trace');
  action();
  if (waitWhich) waitFor(waitWhich, waitPattern);
  return { c0, t0 };
}

/** 列出容器内已安装实例（`ls files/virtual/data`）。 */
function listInstances() {
  try {
    return runAs('ls files/virtual/data')
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean);
  } catch {
    return [];
  }
}

function firstProbeInstance() {
  return listInstances().find((x) => /^com\.sandbox\.probe_\d+$/.test(x)) || null;
}

/**
 * 清掉探针的 Activity，让它下次真正走 onCreate。
 *
 * 为什么必须做：`LAUNCH_ACTIVITY` 走 `not-rewritten`，若 `P1$Standard00` 的 task 已在栈顶，
 * AMS 回 `code=3`（DELIVERED_TO_TOP）⇒ 投给**已有实例**（onNewIntent），`onCreate` 不重跑
 * ⇒ `x1-result.txt` / `x2-result.txt` 不写新行（2026-12-10 实测踩到）。
 */
function clearProbeTask() {
  const id = firstProbeInstance();
  if (!id) return;
  broadcast('STOP', ['--es instance', id]);
  sleepSync(2500);
  broadcast('RECONCILE');
  sleepSync(2500);
}

/** 取 X3 的两侧结果行（发起方 x3-result.txt + 被调方 p2 的 x3-result.txt）。 */
function resultLines() {
  const out = [];
  for (const inst of listInstances()) {
    if (!inst.startsWith('com.sandbox.probe')) continue;
    try {
      const txt = runAs(`cat files/virtual/data/${inst}/files/x3-result.txt`);
      for (const l of txt.split('\n')) {
        if (l.trim()) out.push(`${inst}: ${l.trim()}`);
      }
    } catch {
      /* 该实例没有这个文件 */
    }
  }
  return out;
}

console.log(`[golden] device=${SERIAL} pkg=${PKG}`);

// 0) 清场
{
  const { c0 } = step(() => broadcast('RECONCILE'), 'checks', 'S tasks TASKS slots=');
  broadcast('TASKS');
  waitFor('checks', 'S tasks TASKS slots=');
  record('step0', newLines('checks', c0, '^S tasks '));
}

// 1) 首次启动
{
  const { c0 } = step(
    () => broadcast('LAUNCH', ['--es pkg mark.via']),
    'checks',
    'S tasks SLOT slot=0 state=',
  );
  broadcast('TASKS');
  waitFor('checks', 'S tasks TASKS slots=');
  record('step1', newLines('checks', c0, '^S tasks '));
}

// 2) 新开窗口（第二个 stub ⇒ 第二个 affinity）
{
  const { c0 } = step(() => broadcast('LAUNCH_NEW', ['--es pkg mark.via']));
  sleepSync(6000);
  broadcast('TASKS');
  waitFor('checks', 'S tasks TASKS slots=');
  record('step2', newLines('checks', c0, '^S tasks '));
}

// 3) 跨 guest 启动（探针 X1 独立入口）—— 采 hook 插桩 + 改写记录
{
  // 先清探针 task：否则 ProbeX1Activity 会被 code=3 投递到已有实例（走 onNewIntent），
  // onCreate 不重跑 ⇒ x1-result.txt 不写新行（2026-12-10 实测踩到）。
  clearProbeTask();
  const { c0, t0 } = step(
    () =>
      broadcast('LAUNCH_ACTIVITY', [
        '--es pkg com.sandbox.probe',
        '--es activity com.sandbox.probe.ProbeX1Activity',
      ]),
    'trace',
    'start REWRITTEN: ComponentInfo\\{mark.via',
  );
  sleepSync(4000);
  broadcast('TASKS');
  waitFor('checks', 'S tasks TASKS slots=');
  record('step3', newLines('trace', t0, 'start REWRITTEN|start RESULT|start seen|hook '));
  record('step3', newLines('checks', c0, '^S tasks |^S hook '));
}

// 4) 回收：adopted orphan / orphan-remains / reclaimed / hook 打点
{
  const { c0 } = step(() => broadcast('RECONCILE'));
  sleepSync(3000);
  record(
    'step4',
    newLines('checks', c0, 'adopted orphan|orphan-remains|reclaimed|adopt-scan|^S tasks |^S hook '),
  );
}

// 5) 跨 guest + 隐式 intent + data（X2：让 via 打开 bing）
{
  clearProbeTask();
  const { c0, t0 } = step(
    () =>
      broadcast('LAUNCH_ACTIVITY', [
        '--es pkg com.sandbox.probe',
        '--es activity com.sandbox.probe.ProbeX2Activity',
      ]),
    'trace',
    'start REWRITTEN: ComponentInfo\\{mark.via',
  );
  sleepSync(4000);
  broadcast('TASKS');
  waitFor('checks', 'S tasks TASKS slots=');
  record('step5', newLines('trace', t0, 'start REWRITTEN|start RESULT|start seen|hook '));
  record('step5', newLines('checks', c0, '^S tasks |^S hook '));
}

// 6) 探针调探针 + 字符串回调（X3：probe → p2）
{
  clearProbeTask();
  const { c0, t0 } = step(
    () =>
      broadcast('LAUNCH_ACTIVITY', [
        '--es pkg com.sandbox.probe',
        '--es activity com.sandbox.probe.ProbeX3Activity',
      ]),
    'trace',
    'ProbeX3ResultActivity',
  );
  sleepSync(3000);
  record('step6', newLines('trace', t0, 'start REWRITTEN|start RESULT|hook '));
  record('step6', resultLines());
  broadcast('TASKS');
  waitFor('checks', 'S tasks TASKS slots=');
  record('step6', newLines('checks', c0, '^S tasks |^S hook '));
}

// 7) 停止实例（看 released / stop 打点）
{
  const { c0 } = step(() => {
    const id = firstProbeInstance();
    if (id) broadcast('STOP', ['--es instance', id]);
  });
  sleepSync(4000);
  record('step7', newLines('checks', c0, '^S slot |released|stopped|^S tasks '));
}

// ---------------- 输出 ----------------

const header = [
  '# 真机 golden（自动采集，勿手改）',
  '# 场景：RECONCILE -> LAUNCH -> LAUNCH_NEW -> ProbeX1Activity -> RECONCILE',
  '# 归一化：taskId/pid/instanceId 时间戳/seq/ts/token/flags 已替换为占位符',
  '',
];
const body = header.concat(steps).join('\n') + '\n';

if (dry) {
  console.log(body);
} else {
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, body, 'utf8');
  console.log(`[golden] wrote ${outPath} (${steps.length} lines)`);
}
