# 评估：对照 AOSP 源码，JNI（L3）与 native（L5）还要做多少 —— 以及项目现状的能力与缺陷

- 数据来源：**设备实际 `core-libart.jar` / `core-oj.jar` 的 dex**（Android 15，`0f59779` 包），
  用 `tools/tmp/dex-native-signatures.py`、`tools/tmp/ufs-sigs.py` 解析；原生签名是权威的（比联网查 AOSP 主干更准）。
- 用途：给出 JNI/native 两侧的**工作量清单**、项目**已有能力**与**明确缺陷**。

---

## 一、JNI（L3，`RegisterNatives`）的权威清单

### 1.1 `libcore.io.Linux` —— **共 150 个 native 方法**，其中**文件相关 12 个**

| 方法 | 返回类型 | 参数 | 已实现？ | 复杂度 |
| --- | --- | --- | --- | --- |
| `open` | `java.io.FileDescriptor` | `String,int,int` | ✅ | **高**（要构造 fd：`FileDescriptor.setInt$`） |
| `stat` | `android.system.StructStat` | `String` | ✅ | **高**（构造 StructStat，字段多） |
| `lstat` | `StructStat` | `String` | ✅ | 高（同 stat） |
| `fstat` | `StructStat` | `FileDescriptor` | ✅ | 高 |
| `access` | `boolean` | `String,int` | ✅ | 低 |
| `readlink` | `String` | `String` | ✅ | 低 |
| `mkdir` | `void` | `String,int` | ✅ | 低 |
| `unlink` | `void` | `String` | ✅ | 低 |
| `rename` | `void` | `String,String` | ✅ | 低（双路径翻译） |
| **`statvfs`** | `StructStatVfs` | `String` | ❌ **未实现** | 中（需构造 StructStatVfs） |
| **`fstatvfs`** | `StructStatVfs` | `FileDescriptor` | ❌ | 中 |
| **`listxattr`** | `String[]` | `String` | ❌ | 低（但**未实现**） |

> **关键事实**：`libcore.io.Linux` **没有 `opendir`/`readdir`**（设备 dex 已确认）。
> 目录列举在 **`java.io.UnixFileSystem`** 里 —— 这正是历史上"给 `Linux` 注册 `opendir` 导致整批 `code=-1`"事故的根源。

### 1.2 `java.io.UnixFileSystem` —— **共 43 个 native 方法**，其中文件相关约 20 个

已实现 8 个：`list0`、`createDirectory0`、`createFileExclusively0`、`getBooleanAttributes0`、
`getLastModifiedTime0`、`setLastModifiedTime0`、`setReadOnly0`、`canonicalize0`。

**未实现但会影响文件可见性的**（从 dex 清单里挑）：

| 方法 | 返回 | 说明 | 复杂度 |
| --- | --- | --- | --- |
| `getLength` / `getLength0` | `long` | `File.length()` | 低 |
| `checkAccess` | `boolean` | `File.canRead/canWrite` | 低 |
| `delete` / `delete0` | `boolean` | `File.delete()` | 低 |
| `getNameMax` / `getNameMax0` | `int`/`long` | 路径长度限制（跨版本签名不同：`I` 与 `J` **同时存在**） | 低但**要按版本选** |
| `getSpace` | `long` | `File.getUsableSpace()` | 中 |
| `compare` | `int` | 路径比较 | 低 |
| `getDefaultParent` / `getSeparator` / `getPathSeparator` | — | 平台常量 | 无需 hook |

### 1.3 JNI 侧的工作量估算

| 项 | 数量 | 单方法成本 | 说明 |
| --- | --- | --- | --- |
| **已完成（代码在，默认关）** | 16 | — | 需要**语义回归**：A 族抛 `ErrnoException`、B 族返回 `null/false/0` |
| **必须补（阻塞文件可见性）** | 4–6 | 0.5–1 人日/个 | `getLength0`、`checkAccess`、`delete0`、`getNameMax0`、`statvfs` |
| **返回对象构造（复用一次）** | 2 类 | 2–3 人日 | `StructStat`/`StructStatVfs` 的字段填充（可按 `Libcore.os.lstat` 的字段序） |
| **装机验证（真实应用）** | — | 2–3 人日 | Via（`exists/listFiles/长度`）+ MT（文件浏览）+ 一个下载类应用 |
| **合计（可用版）** | — | **6–10 人日** | 不含跨版本适配 |

---

## 二、native（L5，GOT patch）的权威清单与缺口

### 2.1 当前覆盖：**27 个符号**（含 `__system_property_get`、`dlopen` 等非路径项）

路径相关的（能真正做重定向的）：

```
open, openat, access, stat, lstat, readlink, fopen,
open64, openat64, fopen64, mkdir, mkdirat, unlink, unlinkat, rename, opendir
```

### 2.2 对照 bionic 的缺口

| 缺口 | 为什么重要 | 工作量 |
| --- | --- | --- |
| **fortify 变体 `__open_2` / `__openat_2` / `__read_chk`** | 使用 `-D_FORTIFY_SOURCE` 编译的库（含系统组件）会走这些符号；只 patch `open` 会**漏掉一部分调用** | 中：需要按 bionic 的 `__open_2` 语义（拒绝 `O_CREAT`）实现 |
| **`statx`（Android 11+）** | `libcore`/新库可能直接用 `statx` | 中：`struct statx` 字段映射 |
| **`faccessat` / `faccessat2`** | `access` 的 at 变体 | 低 |
| **`renameat` / `renameat2`** | 已 patch `rename` 但未 patch `renameat` | 低 |
| **`readlinkat`** | 已 patch `readlink` 未 patch `readlinkat` | 低 |
| **`rmdir`** | 未 patch | 低 |
| **`__statx` / `stat64` / `lstat64` / `fstatat`** | 32 位与旧库路径 | 低（arm64 主要看 `stat`/`statx`） |

**工作量**：约 **2–4 人日**（都是薄封装 + 少量字段映射），但需要**逐个在设备上确认 PLT 里是否真的存在**（我们已有 `tools/tmp/plt-symbols.mjs` 可直接扫）。

### 2.3 native 侧真正的难点（不是"加符号"，而是这三件）

| # | 难点 | 现状 |
| --- | --- | --- |
| 1 | **PLT 与 JNI 语义分裂** | `File.mkdirs/exists/listFiles` 走 JNI（不被 patch），`FileOutputStream` 走 PLT（被 patch）⇒ 同进程两套路径语义（本日 ENOENT 的直接原因） |
| 2 | **真路径被全局 sdcard 规则吞掉** | `/storage/emulated/0/` → `<sandbox>/sdcard/` 会把 `/storage/emulated/0/vsandbox/…` 也翻译走 ⇒ B 态在 patch 下不可用 |
| 3 | **`opendir` 的返回 `DIR*` 无法翻译内部 `d_name`** | 只能翻译目录路径本身；如果 app 拿 `readdir` 的 `d_name` 再拼绝对路径，会拼出**未翻译**的路径 |

---

## 三、项目目前的能力（可用的部分）

| 能力 | 状态 | 证据 |
| --- | --- | --- |
| Java 层路径 getter（`VirtualContext`） | ✅ 可用 | `getFilesDir/getExternalFilesDir/...` 14 个 getter，B 态/合成态/沙箱态三态 |
| 路径规则表 + 最长前缀匹配 | ✅ 可用，有 host 测试 | `AppRedirections` + `path_rules.cpp` + `AppRedirectionsTest`（10 条） |
| 库过滤（四级判据 + 图形栈排除） | ✅ 可用 | `lib_filter` + `golden` 向量 21 条 |
| GOT patch 覆盖面 | ✅ 27 符号 / 可 patch 81 库（`openDiag`） | `hook stats applied=81 slots=97` |
| launcher 级 Java I/O hook（JNI） | ⚠️ **代码在、默认关** | `install_java_io_hooks` 16 方法，`javaIo=false` |
| `/proc` 伪造、属性伪造、seccomp 归因 | ✅ 有 | `spoof=7~11`、`maps_lines=3265` |
| 诊断体系 | ✅ 强 | `checks.log` / `debug-trace.log` / `libc-trace.log` / breadcrumb / hook stats |
| **B 态（vsandbox 真路径）** | ⚠️ **只在"不 patch"时可用** | 22:12 `applied=1` 成功；23:0x `applied=81` 全 ENOENT |

---

## 四、项目目前的明确缺陷（按影响排序）

| # | 缺陷 | 影响 | 修法 | 工作量 |
| --- | --- | --- | --- | --- |
| **1** | **B 态与 patch 互斥**：`/storage/emulated/0/` 全局规则吞掉 vsandbox | `openDiag`/G3 一开，保存与主页全部 ENOENT | vsandbox **identity 规则**（同值，最长前缀压过） | **0.5 人日** |
| **2** | **bind 时漏建内部目录**：只建了 `external_data/{files,cache}` | 首次写 homepage `ENOENT` | bind 时补建 `vsandbox/<pkg>/{files,cache}` | 0.5 人日 |
| **3** | **Java 层 `exists/listFiles` 完全没被覆盖** | 离线列表看不到已保存文件；`getLength` 等也一样 | JNI（L3）启用 + 补 4–6 个方法 | **6–10 人日** |
| **4** | **PLT/JNI 语义分裂** | 目录与文件落在两棵树 | 同 #3；L5 侧加"真路径透传" | 含在 #1/#3 |
| **5** | **fortify/at 变体未覆盖**（`__openat_2`、`statx`、`renameat`…） | 部分库/新 API 漏翻译 | L5 补 2–4 人日 | 2–4 人日 |
| **6** | **`opendir` 的 `d_name` 不可翻译** | app 若用 `readdir` 结果拼绝对路径，会拼出未翻译路径 | 只能靠 L3（Java 侧 `list0` 返回完整路径） | 含在 #3 |
| **7** | **`install_java_io_hooks` 未做真实应用回归** | 一开就可能重演 v141（Via 不可交互） | 先在"只统计不翻译"模式跑 Via/MT | 2–3 人日 |

---

## 五、结论与建议顺序

### 5.1 一句话结论

> **native（L5）缺的是"薄符号"（2–4 人日）和两条设计修正（identity 规则、预建目录，1 人日）；
> JNI（L3）缺的是"语义正确性"（6–10 人日），而且它是唯一能覆盖 `exists()/listFiles()` 的手段。**

### 5.2 建议顺序（按"每步都能独立验证"排）

| 步骤 | 动作 | 判据 | 工作量 |
| --- | --- | --- | --- |
| **S1** | vsandbox identity 规则 + bind 预建 4 目录 | `openDiag=1` 下 via 主页**自动**出现、保存成功、离线列表能看到 | 1 人日 |
| **S2** | L5 补 fortify/at 变体（`__openat_2`、`statx`、`renameat`、`readlinkat`、`rmdir`） | 用 `plt-symbols.mjs` 扫 via/libmonochrome 的 PLT 确认必要性后再加 | 2–4 人日 |
| **S3** | L3 逐方法启用：先 `open/stat/access/mkdir/unlink/rename`，跑"只统计不翻译" | `checks.log` 里统计数与真实文件操作量级相符；Via 可交互 | 3–5 人日 |
| **S4** | L3 补 `list0/getBooleanAttributes0/getLength0/checkAccess/delete0/canonicalize0` | `File.exists/listFiles/length/delete` 与容器视角一致 | 3–5 人日 |
| **S5** | 真实应用回归（Via / MT / 下载类） | 三者的文件浏览、保存、列表都对得上 | 2–3 人日 |
