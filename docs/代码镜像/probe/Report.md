# probe/Report.kt（Java）—— 报告收集与输出

> 代码：`probe/src/main/java/com/sandbox/probe/Report.java`（329 行）
> 最近改动：2026-12-04 新增 `env()` 环境快照
> 相关：`设计-探针证据与容器证据交叉验证.md`

## 职责

把探针采到的东西**输出成可被外部读取的报告**：

- 维护三组有序数据：`TIMELINE`（启动时序）、`PROVIDER`（Provider 阶段结果）、`WEBEXT`（WebView 实验）
- 提供 `env()` 环境快照（**探针看到的 vs 期望的**）
- 三通道输出：logcat 分块 base64 / 内部 `files/probe-report.json` / 外部 `getExternalFilesDir()`

**不负责**：
- 判定"容器是否骗过去" —— 探针只报观测，结论由 `tools/probe/reconcile.mjs` 三方对账得出
- 采集各项 —— 那是 `ProbeRunner` / `NativeProbe` / `UiProbe` 的事

## 函数

| 函数 | 签名 | 说明 |
| --- | --- | --- |
| `mark` | `static void mark(String phase)` | 记一个启动时序点（uptime/wall/pid/process） |
| `put` | `static void put(...)` | 记一条 entry（id/group/name/value/status） |
| `webext` | `static void webext(...)` | 记一条 WebView 实验结果（与 entries 同构） |
| `timeline` / `providerEntries` / `webextEntries` | 只读访问器 | 供 `ProbeRunner` 组装根 JSON |
| **`env`** | `static JSONObject env(Context)` | **环境快照**：`packageName` / `expectedPackage` / **`identityReady`** / `dataDir` / `filesDir` / `processName` / `uid` / `pid` / `uptimeMs` / `props`（9 个 `debug.*` 键的当前值） |
| `propsSnapshot` | `private static JSONObject` | 反射 `SystemProperties.get` 读 9 个键（空串=未设置） |
| `sysProp` | `private static String` | 单个 prop 读取，失败返回空串 |
| `flush` | `static void flush(Context, JSONObject)` | 三通道输出 |
| `flushEarly` | `static void flushEarly(Context, String)` | 早期落盘（Activity 崩溃但 Provider 已跑完的场景） |
| `putFatal` | `static void putFatal(JSONObject, Throwable)` | 把异常写进 payload |
| `currentProcessName` | `static String` | `Application.getProcessName()` |

## 偏差登记

| # | 偏差 | 类型 | 说明 |
| --- | --- | --- | --- |
| 1 | **三通道输出**（logcat base64 + 内部文件 + 外部文件） | **必要** | ① logcat 不依赖包是否安装/`run-as`，覆盖"卸载后再作为 guest 导入"的场景 ② 内部文件供 `run-as` 拉取 ③ 外部 `getExternalFilesDir` 在 release 无 `run-as` 时仍可 `adb pull` |
| 2 | logcat 用**分块 base64**（1800 字符/块） | **必要** | logcat 单条有长度上限；base64 避免日志里的换行破坏 JSON |
| 3 | **`env.identityReady`** 是探针里**唯一**"结果明确"的新判定 | **必要** | `getPackageName() != BuildConfig.APPLICATION_ID` ⇒ 身份替换未生效；此时所有"拼路径"项测的是宿主目录，会给出**假 ok**。这个判定不依赖被测对象（期望值是编译期常量） |
| 4 | `env.props` 用**反射** `SystemProperties` 而非 `exec getprop` | 中性 | 避免起子进程（`exec` 在 guest 里可能被拦且慢）；代价是依赖隐藏 API |
| 5 | `flushEarly` 与 `flush` 的输出格式**不同**（前者没有 `entries`） | 已知 | `flushEarly` 只给 `timeline`+`provider`，用于"Activity 崩溃"场景；消费方要区分 `stage` 字段 |

## 约束与坑

1. **`env.identityReady=false` 时，路径类项（`J26/J27`、`N03–N09`、`N13–N15`）的 ok 不可信** ——
   这是"假 ok"的机器可读信号（2026-12-04 实测：首跑 `packageName=com.nextvm.app` 而期望是 `com.sandbox.probe`）。
2. **`props` 只有 9 个键**：新增开关要同步这张表，否则报告里看不到"当时那个开关是什么值"。
3. **`flush` 的三通道任一失败都不抛**（各 try 独立）—— 因为报告本身不能因为写盘失败而丢失。
4. **`getExternalFilesDir` 在容器里可能返回 null** → 已有 `FILE_EXT null` 的日志标记，不要当成"报告没生成"。
5. `BuildConfig.APPLICATION_ID` 是**编译期常量**（`applicationId = "com.sandbox.probe"`）；
   若将来改包名，这里自动跟随，不需要改代码（用户 2026-12-04 选定的方案 B）。
6. **探针不依赖 `core:common`**（避免把容器模块拖进探针），所以 `props` 的键名是**硬编码字符串**，
   与 `DebugFlags` 的常量表要人工保持一致。
