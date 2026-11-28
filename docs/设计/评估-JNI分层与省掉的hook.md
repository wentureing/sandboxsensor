# 评估：JNI（RegisterNatives）为什么暂停、hook 分层与依赖、以及"JNI 做好后能省掉什么"

- 用途：回答 2026-11-28 的三问；为"B 态与 patch 互斥"找结构性出路。
- 依据：`架构-Java层路径重定向-施工方向与方案.md`、`架构-hook实现现状-代码为准.md`、
  `架构-路径转换分层现状与重复设计.md`、`架构-迭代史与设计意图.md`、`设计-JNI签名权威来源与版本跟随.md`、
  以及本日 trace 实测。

---

## 一、之前为什么暂停 JNI 开发（5 条真实困难，都有事故记录）

| # | 困难 | 事故/证据 | 性质 |
| --- | --- | --- | --- |
| **1** | **失败语义必须逐方法对齐**：A 族（`libcore.io.Linux.*`）**抛 `ErrnoException`**、B 族（`java.io.UnixFileSystem.*0`）**返回 `null/false/0`** | v141 只对齐成功路径 ⇒ **Via 完全不可交互**；v147 三次事故：① 把 B 族写法（返回 false）用在 A 族 `access` 上 ⇒ "Via 工具栏点不动"；② A 族 `open` 返回 null 不抛 ⇒ `FATAL: isSocket$() on null`；③ B 族 `canonicalize0` 该成功时抛异常 ⇒ `StorageManager: Failed to get canonical path` | **语义性**（不是笔误） |
| **2** | **`RegisterNatives` 是"全或无"**，错误只有 `code=-1` | v141 曾给 `libcore.io.Linux` 注册了**该类不存在的** `opendir` ⇒ **整批 16 个方法全失败**，`javaIo` 从未真正装上（这也是 upstream 遗留 `hooked_java_linux_opendir` 死代码的由来） | **可诊断性** |
| **3** | **返回对象构造复杂** | `open` 必须返回 `FileDescriptor`（要 `setInt$` 注入 fd）；`stat` 必须返回 `android.system.StructStat`（**注意不是 `libcore.io`**，v141 就崩在包名上） | **实现成本** |
| **4** | **JNI 签名随版本变** | `libcore.io.Linux` 有 **134 个 native 方法**，文件相关的 8 个签名必须与设备 `core-libart.jar` 一致；`java.io.UnixFileSystem.*0` 另有 8 个 | **跨版本维护** |
| **5** | **风险面最大** | 覆盖 boot classpath 的 native 方法 ⇒ 一个 bug 影响**该进程所有 Java 文件 I/O**；v141 的后果就是"整个 app 不可交互" | **风险等级** |

**当前状态**：代码里 `install_java_io_hooks`（16 个方法）**存在但默认不安装**（`debug.nextvm.javaIo=false`）；
v148 已做"语义等价重构"（`ErrnoException`/EINTR/引用缓存），但仍**未做真实应用回归**。

---

## 二、Android 体系内的 hook 分层（六层，含上下依赖）

```
L0  guest 应用代码（Java / native）
      ├─(a) context.getFilesDir() 等 ─────► 经 L1
      ├─(b) new File("/storage/emulated/0/Android/data/<pkg>/files/a") ─► 绕过 L1，直落 L3
      └─(c) app 自己的 .so 直接调 libc ───► 绕过 L1/L2/L3，直落 L5
                    ↓
L1  VirtualContext（Java，override Context getter）        ← 只影响"取路径"的调用方
L2  PackageManagerProxy（Binder 代理，改 ApplicationInfo 各路径）
L3  Java native（RegisterNatives）：libcore.io.Linux.* + java.io.UnixFileSystem.*0
                    ↓  （内部实现里最终调 libc）
L4  translatePath + 规则表（Kotlin 纯逻辑，native 侧有一份镜像 g_path_redirects）
                    ↓
L5  native GOT patch（libc 的 PLT 槽：open/openat/access/stat/lstat/readlink/fopen/mkdir/unlink/rename/opendir）
                    ↓
L6  内核（seccomp USER_NOTIF 只能在这里插一层，用于拦 syscall）
```

### 2.1 上下依赖的三条关键事实

| 事实 | 含义 |
| --- | --- |
| **L1/L2 只在"app 愿意问容器"时有效** | app 自己拼字符串（`/storage/emulated/0/...`）**完全绕过 L1** |
| **L3 覆盖"所有 Java 文件 I/O"** | 因为 `java.io` 与 `android.system.Os` 最终都落到 `libcore.io.Linux.*` / `UnixFileSystem.*0` |
| **L5 覆盖"所有 native 库的 PLT 调用"** | 只要那个库被 patch 且符号在它的 PLT 里；**但完全看不到 JNI 直接调用**（这也是 `opendir/access/stat` 埋点零调用的原因） |

### 2.2 **关键旁路：WebView（`libmonochrome_64.so`）走 L5，不走 L3**

本日实测：

```
open ret=-1 err=2 who=libmonochrome_64.so  path=/storage/emulated/0/vsandbox/.../百度一下.mht
```

⇒ **保存网页由 Chromium 的 native 库执行**，它不经过 `libcore.io.Linux`。
**所以"只做 JNI"永远救不了 WebView 保存**，必须同时有 L5（或其豁免）。

### 2.3 同一层内还有"PLT vs JNI"的分裂（本日新发现）

| 操作 | 通路 | 会被 L5 patch 到吗 | 会被 L3 覆盖吗 |
| --- | --- | --- | --- |
| `File.mkdirs()` | JNI（`Linux.mkdir`） | ❌ | ✅（若安装） |
| `File.exists()` | JNI（`Linux.access`） | ❌ | ✅ |
| `File.listFiles()` | JNI（`UnixFileSystem.list0`/`Linux.opendir`） | ❌ | ✅ |
| `FileOutputStream.write` | `libjavacore` 的 **PLT `open`** | ✅ | ✅（L3 拦截后就不再到 PLT） |

⇒ **只做 L5 时，"眼睛"（exists/listFiles）不翻译、"手"（open）翻译 ⇒ 语义分裂**（本日 B 态 ENOENT 的根因）。

---

## 三、如果 JNI 做好了，哪些 hook **不用做**

### 3.1 覆盖矩阵

| 场景 | 现在依赖 | JNI 做好后 | 结论 |
| --- | --- | --- | --- |
| Java `File` / `FileInputStream` / `FileOutputStream` | L5 patch `libjavacore` | **L3 全覆盖**（`Linux.open`/`UnixFileSystem.*0`） | **省掉对 `libjavacore` 的 GOT patch** ✅ |
| **Java `File.exists()` / `listFiles()`** | **完全没有**（L5 拦不到） | **L3 覆盖** | **这是现在唯一的空白，JNI 是唯一解** ✅ |
| `android.system.Os.*` | L5（若经 PLT） | L3 | 省 ✅ |
| **app 自己的 `.so` 直接调 libc** | L5 | **仍需 L5** | 不能省 ❌ |
| **WebView / Chromium（`libmonochrome_64.so`）** | L5 | **仍需 L5** | 不能省 ❌（保存网页就是这条） |
| `libsqlite` / `libandroidfw` 等系统库 | L5（若在 allow） | **仍需 L5** | 不能省 ❌ |
| 直接 `syscall(SYS_openat)` | 无（除 seccomp 归因） | 无 | 需要 seccomp ❌ |

### 3.2 一句话结论

> **JNI 做好后，可以彻底省掉"对 `libjavacore` 的 GOT patch"和"Java 层相关符号的 PLT 覆盖"，
> 并第一次真正覆盖 `exists()/listFiles()`；但 native 库（WebView、sqlite、app 自己的 .so）仍必须靠 L5。**

### 3.3 这对当前困境的直接价值（最重要）

| 现在的问题 | JNI 做好后的变化 |
| --- | --- |
| **B 态（vsandbox 真路径）与 patch 互斥**：`openDiag`/G3 一开，`/storage/emulated/0/` 规则把 vsandbox 也翻译走 ⇒ ENOENT | **Java 层改由 L3 翻译，可以精确地"对 vsandbox 不翻译"** ⇒ Java 侧不再需要 patch `libjavacore` ⇒ **B 态在 Java 侧稳定** |
| `exists()/listFiles()` 看不到真实情况 | L3 可统一"眼睛"和"手"的语义 ⇒ **列表能看到保存的文件** |
| WebView 保存（`libmonochrome`）仍走 L5 | **仍需 identity 规则**（例外条款）+ 预建目录 |

⇒ **推荐组合**：
1. **L3（JNI）覆盖 Java 层**，并在实现里**对 `/storage/emulated/0/vsandbox/` 直接透传（不翻译）**；
2. **L5 只 patch 白名单 native 库**（`libmonochrome` 等），同样加"vsandbox 透传"；
3. **不再需要 patch `libjavacore` 的 GOT** ⇒ 22:12 的"能跑"与 23:0x 的"被翻译"这对矛盾从根上消失。

### 3.4 因此的施工优先级（建议）

| 顺序 | 动作 | 理由 |
| --- | --- | --- |
| 1 | **先做 L5 的 vsandbox 透传（identity 规则）** | 1 行规则，立刻能让 B 态在 `openDiag` 下工作，验证"互斥"结论 |
| 2 | 再补 bind 时预建 4 个目录 | 兜住首次写 |
| 3 | 最后才做 L3（JNI），并**只启用 `open/stat/access/mkdir/unlink/rename/list0`** 这几个 | 逐方法对齐失败语义，避免 v141 的整批失败；先在"只统计不翻译"模式跑一轮 |
