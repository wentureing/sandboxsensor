# 调研：Gaia（`com.app.hider.master.pro.cn`）为什么能把 deepseek 跑到登录页（2026-12-13）

> 触发：用户发现「Gaia 至少能把 deepseek 启动到登录页」，要求检查它的技术。
> 对照：我们的容器里 deepseek 稳定崩在 APMPlus（`oz6.H0` 读 static 为 null，见
> `记录-20261212-deepseek启动崩溃采样.md`）。

---

## 一、结论先说

| 项 | Gaia | 我们 | 是否差异 |
| --- | --- | --- | --- |
| APMPlus 初始化 | ✅ 成功（`APM-CPU : config: CpuConfig{…}`、`act=apmplus.com.deepseek.chat` 广播发出、`libapminsighta.so` 加载 ok） | ❌ 崩在 `oz6.H0` | **根本差异** |
| 对 `libapminsighta.so` 的处理 | 未见 patch（该库由 `nativeloader` 正常加载） | **GOT patch 了 11 个符号**：`open/mkdir/dl_iterate_phdr/access/fork/opendir/syscall/mmap/readlink/dlopen/fopen` | **最可能的根因** |
| 进程名（系统面） | `com.app.hider.master.pro.cn:guest2`（**不伪装成 guest 包名**） | `com.deepseek.chat`（`setArgV0` 改成纯包名） | 是，但优先级低 |
| guest 进程数 | 1 个（主进程） | 4 个（主 + 3 子） | 是 |
| 虚拟化实现 | **自研 native**：`libgaianative.so` / `libgaianative_64.so` / `libzeus_direct_dex.so` / `libqmp.so` / `libhelper.so` | 自研 native（`libnextvm` 系） | 同级 |
| 开源框架痕迹 | **无**（`VirtualApp` / `lsplant` / `dobby` / `sandhook` / `whale` / `yuki` / `pine` / `frida` / `xposed` 全部未命中） | 无 | 同级 |
| 额外进程 | 有 `:supervisor`（监督进程） | 无 | 是 |
| 组件命名 | `com.prism.gaia.client.stub.GuestActivityStub` / `GuestServiceStub` / `_gaia_64agent_guest_provider_stub_` | `com.nextvm.app.stub.P{n}$Standard{n}` 等 | 命名差异 |

**一句话**：Gaia 大概率**不 patch 被虚拟 app 自带的 native 库**（或 patch 得远比我们保守），
而我们把 `libapminsighta.so` 的 11 个 GOT 槽全改了 —— **这是当前最强的根因假设**。

---

## 二、Gaia 的静态特征（APK 分析）

`base.apk` 28 399 714 B，版本 `3.5.3_hu`（`versionCode=305016`，`minSdk=21`，`targetSdk=31`）。

### 2.1 native 库（30 个，四 ABI）

| 库 | 大小 | 推断职责 |
| --- | --- | --- |
| `libgaianative.so` | 214 KB | 主 native 引擎（32 位 ABI 都有） |
| `libgaianative_64.so` | 358 KB | 64 位主引擎 |
| **`libzeus_direct_dex.so`** | 14 KB | **直接加载 dex**（绕过标准 ClassLoader 路径） |
| `libqmp.so` | 170 KB | 未知（QMP 缩写；多进程/队列相关） |
| `libhelper.so` | 149 KB | 辅助 |
| `libBugly-ext.so` | 203 KB | 腾讯 Bugly（崩溃上报） |
| `libbeaconid.so` | 106 KB | 腾讯 Beacon（**设备 ID**） |
| `libpangleflipped.so` | 10 KB | 穿山甲广告 SDK |

⇒ 商业产品（腾讯系 SDK 齐全），虚拟化是**自研**，不是套壳开源框架。

### 2.2 dex 与组件

- dex 5 个，合计 ≈ 29.9 MB（`classes.dex` 9.1 MB + `classes2..5`）
- 关键类（字符串命中次数）：
  - `com/prism/gaia/client/stub/GuestActivityStub` ×118
  - `com/prism/gaia/client/stub/GuestServiceStub` ×121
  - `#._gaia_64agent_guest_provider_stub_`（provider stub 的命名模板）
  - `com.prism.hider.HiderAppGlideModule`（宿主是"隐藏大师"）

⇒ 与我们的 stub 机制同构（Activity/Service/Provider 各一套 stub），只是命名不同。

---

## 三、Gaia 的运行时特征（deepseek 在它里面）

```text
ps -A -o PID,USER,NAME | grep -E 'deepseek|gaia|hider'
  9051 u0_a319  com.app.hider.master.pro.cn
 29945 u0_a319  com.app.hider.master.pro.cn:supervisor
 30132 u0_a319  com.deepseek.chat
```

- guest 与宿主**同 uid**（`u0_a319`）—— 与我们一样
- **只有 1 个 guest 进程**（我们是 4 个）
- 系统面进程名是 `r.pro.cn:guest2`（logcat 里的缩写），即 **`宿主:guestN`**，不是 `com.deepseek.chat`
- 有独立的 `:supervisor` 进程（可能是"守护 guest/监控"用途）

启动成功的证据（logcat，pid 30132）：

```text
D nativeloader: Load /data/app/~~w9…==/com.deepseek.chat-…==/lib/arm64/libapminsighta.so using ns clns-8 … ok
I APM-CPU : config: CpuConfig{mFrontCollectInterval=120, mBackCollectInterval=600, mMonitorInterval=120, mEnableUpload=false}
E LoadedApk: performReceive() called targeting raw IIntentReceiver for Intent { act=apmplus.com.deepseek.chat … }
W r.pro.cn:guest2: Failed to create temp profile file for /data/misc/profiles/cur/0/com.deepseek.chat/primary.prof: No such file or directory
```

⇒ **APMPlus 完整初始化**（CPU 采集配置打印、广播发出），只丢 profile 文件（非致命）。

---

## 四、我们的差异（最可能根因）

`hook-syms.log`（我们的容器）：

```text
load monitor hit exit=__loader_android_dlopen_ext
  file=/data/user/0/com.nextvm.app/files/virtual/data/com.deepseek.chat_1797085232912/lib/libapminsighta.so
  who=libnativeloader.so
patch syms: applied=11 jmprel=11 rela_dyn=0
  lib=/data/app/~~VmK8x2==/com.deepseek.chat-VmK8x2==/lib/arm64/libapminsighta.so
  syms=[open, mkdir, dl_iterate_phdr, access, fork, opendir, syscall, mmap, readlink, dlopen, fopen]
dlinfo-probe UNAVAILABLE file=…/libapminsighta.so
```

**11 个符号被改**，其中 4 个是高风险：

| 符号 | 我们的实现 | 风险 |
| --- | --- | --- |
| `mmap` | 纯透传（`hooked_mmap` 只条件打日志 → `real_mmap(...)`） | ✅ 低 |
| `dl_iterate_phdr` | 只打 DIAG 日志 → 透传 | ✅ 低 |
| `syscall` | `va_arg` 读 6 个 long → 转发；**参数个数由 number 决定，多余寄存器被内核忽略** | ⚠️ 中（可变参数，脆弱） |
| `dlopen` | hook + **触发 `patch_newly_loaded_libraries()`（全量 `dl_iterate_phdr` 遍历）** | ⚠️ **中高**：在 APMPlus 库的构造函数内可能触发嵌套/耗时 |
| `fork` | 需确认实现 | ⚠️ 中 |

而 `classify_lib` 的判据是 **应用库无条件 patch**：

```cpp
// 3) 应用/沙箱库：始终 patch
if (has(lib_name, "/data/app/") || has(lib_name, "/data/user/") || has(lib_name, "/virtual/")) {
    return {Decision::kPatch, Reason::kAppLib};
}
```

⇒ **没有"排除某个 app 库"的能力**。`libapminsighta.so` 必然中招。

### 4.1 假设（可证伪）

> **我们 patch 了 APMPlus 的 native 库，破坏了它的初始化 → `oz6.s`（static）保持 null → `oz6.H0` NPE。**
> Gaia 不 patch（或保守 patch）该库 → 初始化成功 → 跑到登录页。

### 4.2 验证实验（最小改动，一次构建）

1. 给 `classify_lib` 加一条**排除**：命中 `apminsight`（或读属性 `debug.nextvm.libDeny`）→ `kSkip`
2. 构建容器 → 装 → 跑 deepseek
3. 判据：
   - `hook-syms.log` 里 `libapminsighta.so` 变成 skipped（不再有 `patch syms:` 行）
   - `logcat -b crash` 不再出现 `oz6.H0`
   - 如果 **仍崩** → 假设被推翻，回到设备身份方向（`ANDROID_ID` 等）

> 这个实验的价值：它是**唯一能把「patch 副作用」与「环境缺失」分开**的手段。

---

## 五、可以借鉴的（按性价比）

| # | Gaia 做法 | 我们的现状 | 建议 |
| --- | --- | --- | --- |
| 1 | 不 patch guest app 自带的 native 库（推测） | **无条件 patch 所有 app 库** | ⭐ 加"app 库 denylist"（最小可行：属性可配） |
| 2 | 系统面进程名用 `宿主:guestN` | `setArgV0` 改成纯包名 | ⚠️ 我们这样做是为了 `processName == packageName`（SDK 判主进程）；**不能简单回退**，需评估 |
| 3 | 只有 1 个 guest 进程 | 4 个（主 + 3 子） | 需要查我们为什么起 3 个子进程（deepseek 声明了 `multiprocess` provider） |
| 4 | 独立 `:supervisor` 进程 | 无 | 中性，暂不需要 |
| 5 | `libzeus_direct_dex`（直接加载 dex） | 标准 `DexClassLoader` | 长期项；`direct_dex` 可能绕过 ClassLoader 特征 |

---

## 六、诚实的边界

- 我**没有**证明 Gaia "没有 patch" —— 读不到它的私有目录与 `maps`（无 root）。这是**基于"它不崩 + 我们 patch 了"的推断**。
- 上述实验能在 5 分钟内把它证伪或证实，所以建议**先做实验，再谈借鉴**。
- 若实验证实，则"给 app 库加 denylist"是**必须能力**，不只是对抗手段 —— 因为 patch 别人的 native 库本身就是高风险动作。
