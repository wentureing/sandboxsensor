# 调研：`secNeoLoadProbe` 的存在价值、APK 解析死代码、seccomp 精细调查工具（2026-12-04）

- 触发：用户要求检查 ① `VAM.secNeoLoadProbe` 实际功能与该不该存在 ② 疑似重复的 APK 解析是否运行到 ③ seccomp 用什么工具精细调查
- 结论摘要：`secNeoLoadProbe` 是**单包专项调查**（应外移+默认关）；`PackageManagerProxy.parseApkDirect` 是**死代码**（可删）；seccomp 用**自有日志 + `/proc` 采样 + 离线 BPF 反汇编**三件套

---

## 一、`VAM.secNeoLoadProbe`：是什么、该不该存在

### 1.1 实际功能（读代码得出）

`VirtualApplicationManager.kt:1287-1760`，**474 行**，CCN 40。**分两段**：

| 段 | 行数 | 对谁执行 | 做什么 |
| --- | --- | --- | --- |
| **前段（通用）** | ~17 行 | **所有 guest** | 2 条 breadcrumb：`guestClassLoader.toString()`、`findLibrary("DexHelper")` |
| **后段（专项）** | **~456 行** | **仅 1 个包**（L1304 `if (packageName != "com.greenpoint.android.mc10086.activity") return`） | secneo 加固（`com.secneo.apkwrapper.H`）的完整调查 |

后段具体手段（v53→v63 逐版本演进）：

| 版本标记 | 手段 |
| --- | --- |
| v53 | `BaseDexClassLoader.findLibrary("DexHelper")` 探测 |
| v55 | 反射 `Class.forName("com.secneo.apkwrapper.H")` + 调 `H.is(0)` |
| v56 | `/proc/self/maps` 前后快照 + 线程 `contextClassLoader` 临时指向 guest CL |
| v58 | **改写 `ActivityThread.mInitialApplication` / `mBoundApplication.appInfo`**（植入 guest Application 实例，让 payload 注册时找到 H） |
| v59 | `NativeHookBridge.readRealMaps()`（绕过 Java 层 fake，读内核真实 maps） |
| v60 | stub base 判别 |
| v63 | 移除 `loadLibrary0` 预加载（注释说明原因） |

### 1.2 该不该存在：**不该留在 VAM 的生产路径**

| 判据（规则 7 四问） | 结论 |
| --- | --- |
| **职责单一？** | ❌ 这是"对一个加固壳的逆向调查记录"，与 VAM 的"生命周期编排"无关 |
| **有害？** | ⚠️ 是：① 占 VAM **27%**（474/1760）② CCN 40 ③ **每个 guest 的 framework bind 都执行 2 条 breadcrumb**（`findLibrary` 会触发 dex 路径查找）④ `v56 probe` 等行会进 guest 的 `breadcrumb-<pid>.log`，**污染 golden 契约的可读性** |
| **可以删？** | ❌ 不建议直接删：这 456 行是"secneo 加固如何绕过"的**唯一知识载体**（含 v58 的 `mInitialApplication` 植入手法） |
| **正确处置** | **外移到 `diag/probe/SecNeoLoadProbe.kt` + `DebugFlags` 开关（默认关）**；或整体归档为文档后删除 |

### 1.3 更大的问题：这个包名在 **10 个文件、42 处**硬编码

| 文件 | 处数 |
| --- | --- |
| **`native-hook.cpp`** | **28** |
| `LoginProbes.kt` | 3 |
| `PluginProbes.kt` | 2 |
| `VAM.kt` | 2 |
| `ActivityManagerProxy.kt` / `GuestStackDumps.kt` / `ProcessSlot.kt` / `VirtualEngine.kt` | 各 1 |
| 测试（`PluginProbesTest.kt` / `GuestStackDumpsTest.kt`） | 4 |

`native-hook.cpp` 的 28 处形态都是：

```c
g_spoofed_package_name == "com.greenpoint.android.mc10086.activity"
```

⇒ **这是"中国移动 App 专项适配"留下的全链路特判**，规则 18.2 所说的"硬编码包名"历史妥协指的就是这一类。

**处置建议（不在本轮执行）**：
1. 全部收拢到一个常量表（`KnownGuests.SECNEO_CMCC`），不再散落 42 处
2. `native-hook.cpp` 的 28 处特判加"是否仍在用"的确认 —— 如果这个 guest 已不再测试，整块可删
3. `secNeoLoadProbe` 移出 VAM + 默认关

---

## 二、APK 解析"疑似重复"：真相是 **一份活代码 + 一份死代码**

### 2.1 两个函数

| 函数 | 位置 | NLOC / CCN | 输出 |
| --- | --- | --- | --- |
| `ApkParser.parseApkManifestDirect(apkPath)` | `core/apk/.../ApkParser.kt:138` | 155 / 33 | `ApkInfo`（通用元数据） |
| `PackageManagerProxy.parseApkDirect(app)` | `core/binder/.../PackageManagerProxy.kt:525` | 154 / 26 | 填充 `VirtualApp` 的 PackageInfo / signingInfo |

### 2.2 是否运行到（**关键发现**）

| 函数 | 调用点 | 状态 |
| --- | --- | --- |
| `ApkParser.parseApk` | `AppManagerViewModel.kt:257`、`:349`（App 管理列表 UI） | ✅ **活的** |
| **`PackageManagerProxy.parseApkDirect`** | **全仓仅 L525 定义**（其余 4 处是函数内部的 `Timber` 日志字符串） | ❌ **死代码** |

### 2.3 死代码的成因（从注释推断）

`PackageManagerProxy.kt:187-194` 的注释：

> v149: legacy GET_SIGNATURES fallback. Disk-registered virtual records … Parse the sandbox APK directly …
> **the same extraction `parseApkDirect` already uses.**

但实际 v149 加的替代实现是 **`fillLegacySignatures`**（L197），它自己调 `getPackageArchiveInfo` ——
**注释里"parseApkDirect already uses"已经过时**：`parseApkDirect` 在 v149 之后没有任何调用者。

⇒ **v149 重构时忘了删旧实现**，注释也没同步。

### 2.4 处置建议

| 项 | 动作 | 判据 |
| --- | --- | --- |
| `PackageManagerProxy.parseApkDirect` | **删除**（154 NLOC / CCN 26） | 删后 `module-test` 绿 + 真机 `J26/J27`、`P28`、`PM` 相关项不退 |
| L187-194 的过时注释 | 同步修正（把"parseApkDirect already uses"改成"fillLegacySignatures 独立实现"） | — |
| `ApkParser.parseApkManifestDirect` | **保留**（活代码） | — |

**注意**：删除前要确认没被反射调用。已 grep `parseApkDirect`（含 `::` 引用），零命中。

---

## 三、seccomp 精细调查：工具清单与建议

### 3.1 先明确现状：seccomp 代码在哪、多大

| 函数 | CCN | NLOC | 作用 |
| --- | --- | --- | --- |
| `sc_serve_notif` | **155** | 461 | 处理 seccomp 用户态通知（每个被拦 syscall） |
| `sc_handle` | **95** | 351 | 请求分发 |
| `sc_arm` | **64** | 256 | 安装 filter |
| `sc_v91_snapshot` | 46 | 91 | 规则快照 |
| `sc_serve_maps` | 41 | 100 | maps 相关处理 |
| `sc_install_filter_ex*` ×4 | 19 各 | 58–78 | filter 安装的 4 个版本 |
| `sc_watchdog_*` | 35 / 27 | 107 / 70 | 看门狗 |
| `sc_task_syscall_sp` | 35 | 58 | 栈指针检查 |

**已经有的诊断**：`files/seccomp-diag.log-<pid>`（自有通道）。

### 3.2 可用的调查手段（Android 15、无 root）

| # | 工具/手段 | 能回答什么 | 可用性 |
| --- | --- | --- | --- |
| **1** | `/proc/<pid>/status` 的 `Seccomp:` 字段 | filter **是否装上**（0/1/2） | ✅ `adb shell` 可读 |
| **2** | `/proc/<pid>/syscall` | 此刻阻塞在哪个 syscall（采样） | ✅ 可读，但只是瞬时值 |
| **3** | **自有 `seccomp-diag.log-<pid>`** | 每个被拦 syscall 的**参数与决策** | ✅ 已在用（CCN 155 那个函数在写） |
| **4** | `seccomp-tools dump -p <pid>` | **完整的 BPF 规则表**（反汇编成人类可读） | ⚠️ 需要 ptrace/读 `/proc/<pid>/mem`；**Android 上 adb shell 通常被 Yama/SELinux 拒**；root 后可 |
| **5** | `seccomp-tools fmt` / `asm` | 把 BPF 在文本与二进制间互转（**离线**） | ✅ 本机可用（Ruby gem） |
| **6** | `scmp_sys_resolver <nr> -a arm64` | syscall 号 → 名字（离线） | ✅ 本机可用（libseccomp-tools） |
| **7** | `strace` | 完整 syscall 轨迹 | ❌ **Android 无 strace**（toybox 不提供） |
| **8** | `bpftrace` / `perf trace` | 内核侧 eBPF 追踪 | ❌ Android 内核通常无 BPF tracepoint / 需 root |
| **9** | `ftrace`（`/sys/kernel/debug/tracing`） | 内核函数追踪 | ❌ 需 root + debuggable kernel |
| 10 | 容器自检 `SELF_CHECK` 广播 | 现有能力是否在线 | ✅ 已在用 |

### 3.3 建议的"三件套"（按性价比）

#### ① 规则快照写盘（**离线可分析**，零 root 依赖）

在 `sc_arm` 成功后，把**规则表的文本形态**写进 `files/seccomp-rules-<pid>.txt`：

```
# 每行一条规则：nr=257(syscall_openat) action=NOTIFY prev=ALLOW cmp=ARG0==AT_FDCWD
```

- 收益：任何时刻都能从 `run-as` 拿到"这次进程装了什么规则"
- 成本：低（规则表本来就在内存里，一次格式化 + 一次写盘）
- **这是 `sc_v91_snapshot` 已有的能力**（CCN 46 / 91 NLOC）—— 检查它是否已经写盘，若没有就补

#### ② 命中聚合（**回答"哪条规则真正在生效"**）

在 `sc_serve_notif` 里按 `(syscall nr, 决策)` 聚合计数，退出时写盘：

```
nr=257 openat hit=128 allow=120 deny=8
nr=56  openat hit=3   allow=3   deny=0
```

- 收益：直接看出"哪些规则是死的"（hit=0）→ 删掉无用规则，`sc_serve_notif` 的 155 CCN 里有很多分支可能永不执行
- 成本：中（要加一个固定大小的计数表 + 聚合写盘）
- **这是精细调查 seccomp 最有价值的一步** —— 它把"155 CCN 里哪些分支是活代码"变成数据

#### ③ `/proc` 采样脚（**快速确认 filter 是否装上**）

```powershell
adb shell "grep -E '^(Seccomp|Name):' /proc/<pid>/status"
adb shell "cat /proc/<pid>/syscall"
```

- 收益：一次确认"filter 装了没"（`Seccomp: 2` = filter 模式）
- 成本：零
- 局限：只能看"是否装上"，看不到规则内容

#### ④ 需要 root 时的补充：`seccomp-tools dump`

```bash
# 需要 root 或 mock-ptrace 权限
seccomp-tools dump -p <pid>
```
把 BPF 反汇编成规则，可验证"我们以为装的规则"与"实际装的"是否一致。

**判断**：日常不用（条件苛刻），但在**排查"规则是否被别的 filter 覆盖"**（多个 seccomp filter 是叠加的，后装的生效）时不可替代。

### 3.4 明确不推荐

| 手段 | 为什么不用 |
| --- | --- |
| `strace` | Android 无此命令；即便移植，ptrace 也需要 debuggable app + SELinux 策略 |
| `bpftrace` / `perf trace` | Android 内核缺少 tracepoint，且需 root |
| 改 `libminijail` 配置 | 上游机制应保留（设计理念 2），只调参数 |

---

## 四、三件事的结论汇总

| # | 事项 | 结论 | 建议动作 |
| --- | --- | --- | --- |
| 1 | `VAM.secNeoLoadProbe`（474 行 / CCN 40） | **单包专项调查**，对通用容器无功能价值；但含"secneo 绕过"知识 | 外移 `diag/probe/` + `DebugFlags` 默认关；42 处硬编码包名收拢成常量表 |
| 2 | `PackageManagerProxy.parseApkDirect`（154 NLOC / CCN 26） | **死代码**（v149 重构后无调用者，注释已过时） | **直接删** + 修注释 |
| 3 | seccomp 精细调查 | 无 root 下最有效的是**自有日志 + 规则快照写盘 + 命中聚合** | 优先做 **②命中聚合**（能把 CCN 155 的死分支变成数据） |
