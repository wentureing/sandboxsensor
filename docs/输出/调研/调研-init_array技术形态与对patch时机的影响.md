# 调研：`.init_array` 里做 I/O 是什么技术形态（含实测）

- 触发：嵌合方案 v2 里提到"patch 晚于该库的 `.init_array`"，需要说清这个形态具体是什么。
- 取证：设备实测 `.init_array` 大小 + 社区手册（[android-security-handbook 17-Libraries](https://github.com/harshdhamaniya/android-security-handbook/blob/main/17-Libraries/README.md)）原文。

---

## 一、一句话定义

> **`.init_array` 是 ELF 的一个节，里面是一个"函数指针数组"；linker 在 `dlopen` 完成重定位后，
> 会依次调用这个数组里的每个函数 —— 全部发生在 `dlopen` 返回之前。**

所以它本质是"**库的自动执行入口**"，等价于"这个库的构造函数"。

---

## 二、三种代码形态（从最常见到最少见）

### 形态 1：C++ 全局对象构造（最常见，往往作者没意识到）

```cpp
// 只要有一个带构造函数的全局/静态对象，编译器就往 .init_array 里塞一条
static std::string g_config = LoadConfigFromFile("/sdcard/sdk.cfg");   // ← 这里的 open 我们拦不到
static Logger g_logger("sdk");                                        // ← 构造里可能 open 日志文件
static std::map<int, std::string> g_table = BuildTable();             // ← 可能读资源文件
```

**这是最容易被忽略的一种**：代码里看不到 `constructor` 字样，但**每个带非平凡构造函数的静态对象**都会生成一个 `.init_array` 条目。

### 形态 2：GCC/Clang 的 `constructor` 属性（显式）

```c
__attribute__((constructor))
static void sdk_init(void) {
    // ← 这段代码在 dlopen 内部执行
    int fd = open("/data/data/com.example.app/files/device_id", O_RDONLY);
    // 或者反调试：
    FILE* f = fopen("/proc/self/maps", "r");
}
```

### 形态 3：显式写进 section（少见，壳/保护常用）

```c
__attribute__((section(".init_array")))
static void (*g_init_ptr)(void) = sdk_init;
```

---

## 三、为什么这里会有 I/O（四类真实用途）

| 用途 | 典型 I/O | 为什么必须放在 `.init_array` |
| --- | --- | --- |
| **SDK 自初始化** | 读配置文件、读上次缓存、打开日志文件 | 希望"库一加载就进入可用状态"，不想让调用方负责初始化 |
| **反调试 / 反 root** | `fopen("/proc/self/maps")`、`access("/system/bin/su")`、`access("/data/local/tmp")` | **越早越好** —— 手册原文："Anti-analysis code that must run before anything else goes in a constructor" |
| **加密壳 / 加固** | 读 key 文件、解密 `.text`、校验自身完整性 | 必须在任何业务代码执行前完成解密 |
| **资源/字体预加载** | `open` 字体、预解析资源表 | 避免首次使用时卡顿 |

---

## 四、时机：手册的权威描述（原文）

> "**Constructors run before you can hook.** Everything in `DT_INIT_ARRAY` executes **inside `dlopen()`**,
> before `System.loadLibrary()` returns and **long before any Java code you might have hooked**."

> "There are therefore **two** distinct 'early' hook points in a native library, and they run in this order:
> `DT_INIT_ARRAY` constructors (**inside `dlopen`**, step 5.7) and then `JNI_OnLoad` (step 6).
> … **Hooking `JNI_OnLoad` is already too late for constructor-resident checks.**"

**linker 的完整顺序**（手册 step 5–6）：

```
5. 处理 .rela.dyn / .rela.plt 重定位
6. 应用 RELRO（mprotect PT_GNU_RELRO 为只读）
7. 依次执行 DT_PREINIT_ARRAY（仅可执行文件）→ DT_INIT → DT_INIT_ARRAY   ← ★ 我们的 patch 在这一步之后
   ↓ dlopen 返回
6'. ART 的 LoadNativeLibrary 执行 dlsym(handle,"JNI_OnLoad") 并调用
```

---

## 五、对我们的具体影响

### 5.1 影响面

`hooked_android_dlopen_ext` 的时序是"**真加载 → patch 新库 → 返回**"，所以：

| 时刻 | 库的 `.init_array` | 我们的 GOT patch |
| --- | --- | --- |
| `dlopen` 内部（step 5–7） | **正在执行** | ❌ **还没装** |
| `dlopen` 返回后 | 已执行完 | ✅ 已装 |
| `JNI_OnLoad` 及之后 | — | ✅ 已装 |

⇒ **只要某库在 `.init_array` 里做了路径 I/O，那次 I/O 的路径不会被翻译。**

### 5.2 实测量级（本机设备）

| so | `.init_array` 大小 | 构造函数个数 | 说明 |
| --- | --- | --- | --- |
| `libprobe.so` | 24 B | **3** | C++ 全局对象 + 可能的属性初始化 |
| `libart.so` | 2 648 B | **331** | ART 自身的初始化（启动时在 zygote 里跑完，不是我们的目标） |
| `libdl.so` | 无 | 0 | 纯转调，无状态 |

**结论**：`.init_array` **不是稀有形态**（一个普通探针 so 就有 3 个），但**"在 `.init_array` 里做路径 I/O"** 集中在**SDK 自初始化 / 反调试 / 加固壳**这几类。

### 5.3 对三个目标的影响判定

| 目标 | 是否有 `.init_array` I/O | 影响 |
| --- | --- | --- |
| **目标 1（via / WebView）** | via **无 native 库**（`so count=0`） | **无影响** |
| **目标 2（MT 文件浏览）** | MT 带加固壳，其壳 so 的 `.init_array` **很可能**读 `/proc/self/maps`、检查 su 路径 | **有影响**：这些检查会看到"真路径"，可能触发风控 |
| **目标 3（跨应用启动）** | 取决于被启动 app 的 native 库 | 视情况 |

---

## 六、如何观测（用现有能力，不需要改代码）

`libcTrace` 现在会把**所有 `/data/data/`、`/data/user/` 的 open/stat/access** 记进 `libc-trace.log`（本轮刚放宽的过滤），格式含 `translated=` / `actual=` / `rules=`。

**判据**：

```
若某次 open 的时间戳 早于 该库的 "patch syms:" 行的时间戳
  ⇒ 那次 I/O 发生在 patch 之前（典型就是 .init_array）
```

**具体做法**（下一轮可执行）：

1. `setprop debug.nextvm.libcTrace 1`
2. 启动一个"运行期 `System.loadLibrary` 自己的 so"的 app
3. 对比 `files/libc-trace.log`（含时间）与 `files/hook-syms.log`（含 `patch syms:` 行）

---

## 七、要彻底解决只能更早介入（三条，都不便宜）

| 方案 | 介入点 | 代价 |
| --- | --- | --- |
| inline hook `soinfo::call_constructors` | `.init_array` **之前** | shadowhook 路线，**已否决**（违背"不做 inline hook"） |
| Zygote 注入（在 fork 前装 hook） | 任何库加载之前 | 需要改容器启动模型，风险极高（且本容器是**多进程 + 无 Zygote 注入**设计） |
| 静态修改 so（重写 `.init_array`） | 修改目标库本身 | 破坏签名、且对已安装 app 不可行 |

**所以这是"已知上限"，不是待修缺陷** —— 与我们"不做 inline hook"的约束一致。

---

## 八、一句话

> **`.init_array` = 库的"自动构造函数表"，linker 在 `dlopen` 内部逐个调用它，
> 全部发生在 `dlopen` 返回之前（手册 §4.4 明确）。**
> **C++ 全局对象构造最常见（探针 so 就有 3 个）；SDK 自初始化 / 反调试 / 加固壳会在里面做路径 I/O。**
> **我们的 patch 只能在 `dlopen` 返回后做 ⇒ 这类 I/O 不被翻译；要更早只能 inline hook（已否决）。**
