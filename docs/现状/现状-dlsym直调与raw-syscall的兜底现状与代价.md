# 现状：`dlsym` 直调与 raw syscall 的兜底 —— 有没有、什么阶段、代价多少

- 触发：嵌合方案 §8.6 把"M3 兜底 R2（`dlsym` 直调 / raw syscall）"列为职责，需要确认**项目里到底有没有这个模块**。
- 取证：容器代码 grep + 主题册 `册-native与hook.md` N-e/N-f + 探针项 `H1`/`N09`。

---

## 一、先给结论

| 绕过方式 | 项目里有没有兜底 | 阶段 | 是否计划做 |
| --- | --- | --- | --- |
| **`dlsym(RTLD_DEFAULT,"open")` 拿到地址后直接调用** | ❌ **没有** | **不存在，且明确不做** | ❌ 不做（原理边界，已登记） |
| **调 libc 的 `syscall()` 函数**（`syscall(SYS_openat,…)`） | ✅ 有（`hooked_syscall`，27 符号之一） | **已实现，但只记日志，不翻译路径** | 保持现状 |
| **真 raw syscall**（内联 `svc #0`，不经过任何 libc 函数） | 🟡 **有诊断能力**（seccomp `USER_NOTIF` + `seccomp-diag.log`） | **已实现（诊断模式）** | ❌ 不做"路径改写"（代价过高，见 §四） |

**一句话**：
> **"兜底 `dlsym` 直调 / raw syscall"这个模块在项目里不存在，且不是"未完成"，而是"明确不做"。**
> 已经存在的是**两层**：`hooked_syscall`（只记日志）+ seccomp（只诊断）。
> M3 里写的"R2 兜底"必须理解为"**兜底的是'库被加载'这个事实**"，**不是**"兜底那一次 `dlsym`/raw syscall 调用本身"。

---

## 二、现状细节（代码级）

### 2.1 `dlsym` 直调：原理上不可覆盖

```c
void* h = dlopen("libc.so", RTLD_NOW);
void* (*real_open)(const char*, int, ...) = dlsym(h, "open");   // ← 拿到真实地址
real_open("/data/data/com.example/x", O_RDONLY);                // ← 不经任何 GOT
```

- GOT patch 改的是"**某个库的 PLT 槽**"；`dlsym` 返回的是**函数真实地址**
- 那条调用是**寄存器间接跳转**（`blr x8`），中间没有任何可改的表
- **唯一拦截方式**：inline hook `open` 的导出函数本体（改指令）→ 本项目**已否决**
- 探针已把它固定为"预期绕过"：`H1.dlsym_bypass` 判据 = **`not-translated errno=2`**（即"绕过成功"才是通过）

**主题册登记**：`N-e` — "`dlsym(RTLD_DEFAULT,"open")` 拿到真实地址后调用 = 绕过 hook（原理边界）"，可信度 **A**。

### 2.2 `hooked_syscall`：拦"函数"，不拦"指令"

| 项 | 事实 |
| --- | --- |
| 位置 | `native-hook.cpp:1378` `hooked_syscall(long number, ...)` |
| 是否在 hook 表 | ✅ `native-hook.cpp:1820` `{"syscall", (void*)hooked_syscall, …}` |
| 是否真打上槽 | ✅ 实测 `hook-syms.log`：`libprobe.so` → `syms=[…,syscall,…]` |
| **它做什么** | **只记日志**（主题册 `N-f`："`hooked_syscall` 只记日志"） |
| **它拦不到什么** | 内联 `svc #0`（编译器直接发出的系统调用指令）**完全拦不到** |

⇒ **它是"观测点"，不是"兜底"**。

### 2.3 seccomp：已有完整实现，但定位是"诊断"

| 项 | 事实（代码） |
| --- | --- |
| 模式 | `sc_install_filter_ex(bool notif, …)`（`:3863`，另有 v89/v91/v92 变体）→ 支持 `SECCOMP_RET_USER_NOTIF` 与 `SECCOMP_RET_TRAP` |
| 调度点 | `:3892` `const unsigned kOutcome = notif ? SECCOMP_RET_USER_NOTIF : SECCOMP_RET_TRAP;` |
| listener | ✅ 有：`SC_NOTIF_RECV`（`:6279`）、`SC_NOTIF_ID_VALID`（`:5459`）、**`SECCOMP_IOCTL_NOTIF_ADDFD`**（`:5024`，"fully consumed by ADDFD (no SEND needed)"） |
| 安装 | `sc_arm(log_path)`（`:6322`）、`:6643` 调用 |
| 输出 | `files/seccomp-diag.log-<pid>.log`（实测存在，42 888 B / 34 118 B） |
| **当前行为** | **记录原始 syscall**（诊断），**不修改路径、不注入 fd** |

⇒ **能力已经具备**（连 `ADDFD` 都在），**缺的是"把它当改写通道用"这个决策**。

---

## 三、开发阶段表

| 模块 | 位置 | 阶段 | 依据 |
| --- | --- | --- | --- |
| `dlsym` 直调兜底 | — | **❌ 不存在（且不做）** | 主题册 N-e；探针 `H1` 固定为"预期绕过" |
| `hooked_syscall` | `native-hook.cpp:1378` | **✅ 已实现（只记日志）** | 主题册 N-f；`hook-syms.log` 实测 |
| seccomp 诊断 | `native-hook.cpp` `sc_*` | **✅ 已实现（诊断）** | `seccomp-diag.log-<pid>.log` 实测在写 |
| **seccomp 路径改写** | — | **⏳ 未开始（不建议做）** | 见 §四 |
| `N3 seccomp 归因`（重构） | `core/seccomp_attr.{h,cpp}` | **⏳ 未开始**（属重构，非功能） | `现状-native全景与计划台账.md` R2-3 |

---

## 四、把 seccomp 升成"路径改写通道"的代价（**这是不建议做的理由**）

### 4.1 性能：热路径灾难

```
每次被 filter 命中的 syscall：
  内核 → SECCOMP_RET_USER_NOTIF → 阻塞调用线程
       → listener 线程 ioctl(RECV) → 处理 → ioctl(SEND)
       → 调用线程被唤醒继续
```

| 维度 | 量级 |
| --- | --- |
| 单次陷入 + 唤醒 | **几 µs ~ 几十 µs**（两次上下文切换 + ioctl） |
| 对照：普通 `open` | ~1–2 µs |
| **放大倍数** | **5–30 倍** |
| 实际负载 | via 冷启动 `open/stat/access` **数百次**；正常 app 每秒数百次 I/O |

⇒ **把所有 I/O 交给 listener 处理，等于给每次文件操作加一个"系统调用级往返"**。
本项目历史上正是因为性能/风险把 seccomp 定位为"只诊断"。

### 4.2 实现复杂度

| 要做的事 | 难点 |
| --- | --- |
| 从 `seccomp_notif` 拿 `args` | 只能拿到**指针地址**，要读对方内存 |
| 读/写对方内存 | 必须 `process_vm_readv` / `process_vm_writev`（或 `ptrace`），且有 TOCTOU 风险 |
| 改写路径字符串 | 需要**新长度不超原缓冲区**，否则要换指针 → 但参数是按值传的指针 → **改不了**（除非改栈/寄存器）|
| 或者用 `ADDFD` 注入已打开的 fd | 只在"能预先把文件打开"时可行（如 `/data/data/<pkg>/x` → 沙箱里对应文件）⇒ 对 `open` 可行、对 `rename`/`unlink` 不可行 |
| race | 用 `SC_NOTIF_ID_VALID` 检查请求是否已失效（`:5459` 已有） |
| **每次变体** | `open`/`openat`/`stat`/`access`/`rename`/`unlink`/`mkdir` … 各自参数布局不同 |

### 4.3 可靠性与可检测性

| 风险 | 说明 |
| --- | --- |
| **listener 卡住 ⇒ guest 全部 I/O 阻塞** | listener 是单点；它一慢，所有被 filter 的线程挂起 ⇒ **ANR** |
| 内核要求 | `SECCOMP_RET_USER_NOTIF` 需 **kernel 5.0+**（Android 10+）；低版本只能 `TRAP` |
| 可检测 | `/proc/self/status` 的 `Seccomp:` 字段直接暴露有 filter；`seccomp` 本身也增加被检测面 |
| 嵌套 | listener 自己也要做 I/O ⇒ 必须确保 listener 不被自己的 filter 命中（否则递归死锁） |

### 4.4 结论：**不做**

| 方案 | 覆盖 raw syscall | 代价 | 判定 |
| --- | --- | --- | --- |
| 保持 seccomp = 诊断 | ❌ 不覆盖（只记录） | 0 | ✅ **现状** |
| seccomp = 改写通道 | ✅ 覆盖 | 性能 5–30×、单点 ANR 风险、实现复杂 | ❌ **不做** |
| inline hook libc `open` 导出 | ✅ 覆盖（含 `dlsym` 直调） | 违反"不做 inline hook" | ❌ 已否决 |

---

## 五、对嵌合方案 §8.6 的修正

原文把 **R2** 写成"兜底 `dlsym` 直调 / raw syscall"，**这个措辞需要改精确**：

| 原措辞 | 修正为 |
| --- | --- |
| M3 兜底"`dlsym` 直调 / raw syscall" | M3 兜底的是"**库被加载这件事**"——即"某库通过我们不认识的通路被加载了"。**它不兜底那一次 `dlsym`/syscall 调用本身** |

**理由**：`dlsym` 直调/raw syscall 是**调用级绕过**（那一次 I/O 不翻译），M3 是**库级兜底**（保证库最终被 patch）。两者层级不同，不能混为一谈。

---

## 六、这些绕过对当前目标的实际影响

| 目标 | 是否受 `dlsym`/raw syscall 绕过影响 |
| --- | --- |
| **via / WebView** | **不受影响** —— via 是纯 Java，`File` I/O 走 `libjavacore` 的 PLT（系统库，不 patch），与 `dlsym`/syscall 无关 |
| MT（带壳） | 壳若用 `dlsym` 取 `open` 做反检测 → **绕过成功**（无法拦）；但这属于**目标④深度欺骗**的范畴，非功能阻断 |
| 跨应用启动 | 不受影响 |

⇒ **当前不必为这两条绕过投入**。
