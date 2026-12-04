# 记录：F1+F2（`59702e3`）首测 —— 同步 patch 生效；native 缺失仅出现在干净安装首启（2026-12-04）

- 版本：`container-baseline-v150-59702e3.apk`（v193，G3 关闭）
- 安装：**干净安装**（卸载 + 清全部 `debug.nextvm.*`）
- 结论：**F1+F2 机制生效（`sync_patch=9~10`、`sync_slow=0`）**；
  native 缺失（89 项）**只在干净安装后的首次启动出现**，重启后 106 项全回归

## 〇、复测（重启容器后，同日补）

| 场景 | 报告项数 | native 项 | `sync_patch` |
| --- | --- | --- | --- |
| 干净安装后**首次**启动 | **89**（缺 22 项全 native） | ❌ 全缺 | 10 |
| **重启容器后**再跑 | **106** | ✅ 17/18 回归（`N00` 本就只在异常时出现） | 9 |

**⇒ native 缺失是"干净安装 + 首次启动"的特例**，与 2026-12-04 上午那次"卡 3:40"同源（首次启动时序），
**不是 F1+F2 的确定性缺陷**。判据：`ok=97 / skipped=7 / fail=2(P28、H8)`。

## 一、结果

### 1.1 同步 patch 生效（本轮主要目标）

```
hook stats: sync_patch=10  sync_slow=0  late_passes=19  late_libs=3  applied=3 slots=29
```

| 指标 | 上轮（`0dbadbc`，门控错误） | 本轮（`59702e3`） |
| --- | --- | --- |
| `sync_patch` | **0** | **10** ✅ |
| `sync_slow` | 0 | **0** ✅（单库 patch 均 <5ms） |
| `late_passes` | 34 | 19（**未达 ≤5 目标**） |

### 1.2 via 正常（用户确认）

进程存活、主页正常显示（"主页"标题 + logo + 搜索框，**内容空白是该页正常形态**，用户已确认）。

### 1.3 ⚠️ native 探针整段缺失

报告只有 **89 项**（golden 107）。缺失的 22 项**全是 native 项**：

```
H1.dlsym_bypass, N00, N02…N16, P28.sdcard_write
```

对照：
- `J26/J27`（Java 层写入）**ok** → 说明跑到了 javaio 大类
- `native_probe.txt` 存在（N06 的写入目标已被创建）
- **但没有 `N00`** ⇒ `probeNative()` 的异常兜底都没触发

## 二、初步判断（待验证）

| 假设 | 支持证据 | 待查 |
| --- | --- | --- |
| **H-A：`NativeProbe.runAll` 卡住后超时返回空** | 与 2026-12-04 上午"卡 3:40"同症状（`native_probe.txt` 有内容但结果不完整） | `runAll` 的 JNI 返回值是否为空/格式错 |
| **H-B：F1+F2 在 `dlopen` 返回点插入同步 patch，干扰了 native 探针** | 本轮才引入同步路径；native 探针里会 `dlsym`/`dlopen` | 关掉同步路径（临时 `patch_just_loaded` 返回 0）对照 |
| H-C：干净安装 + 首次运行导致某前置失败 | 缺失项集中在 native（依赖 libprobe patch 完成） | 看 `awaitLibprobePatched` 是否超时 |

## 三、`late_passes` 未降的原因（已明确）

`sync_patch=10` 成功，但仍有 19 趟异步 pass。原因：**`patch_just_loaded` 返回 0 时无条件投异步**，
而 `dlopen` 的 `filename` 有大量**非 ELF 路径**（`.dex` / `.oat` / `.vdex` / 非共享库），
尾匹配必然找不到 → 返回 0 → 投一趟全量 pass。

⇒ 这正是计划里的 **F3（非 ELF 后缀直接 skip，不投异步）**，未做之前 `late_passes` 降不下来。

## 四、下一步

| 序 | 事项 | 判据 |
| --- | --- | --- |
| 1 | **查 native 缺失**：读 `NativeProbe.runAll` 的返回（临时把 out 长度写进 `checks.log`），或用 H-B 对照（临时禁用同步路径） | 能判出是"卡住"还是"被 F1+F2 干扰" |
| 2 | **F3：非 ELF 后缀 skip** | `late_passes` 从 19 降到个位数 |
| 3 | 复测 | native 22 项回归 + `sync_patch>0` + `late_passes` 下降 |

## 五、取证

- `probe-reports/c-59702e3-cold/probe-report.json`（89 项）
- `probe-reports/c-59702e3-cold/via.png`（via 主页正常）
- 设备：`hook stats` 的 `sync_patch=10 sync_slow=0 late_passes=19`
