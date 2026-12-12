# 变更 — V-4：拆分 VirtualApplicationManager（三类进 guestapp/）

- 日期：2026-12-12
- 容器仓库分支：`baseline-v150`
- 前置：R-1（`fc6e7e6`）、R-2（`299d4be`）、`f1e7238`（R-2 全限定名收尾），CI #48964589648 绿

## 目标

把 1342 行的 `lifecycle/VirtualApplicationManager.kt` 按**职责**拆成三个类，门面只留转发：
bind 编排 / 实例装配 / 记录与生命周期派发。同时在 R-2 之后的包里新建 `guestapp/`（避开与 `com.nextvm.app` 撞名）。

## 影响范围

| 文件 | 类型 |
| --- | --- |
| `core/virtualization/.../guestapp/ApplicationRecord.kt` | 新增（`ApplicationRecord` + `ApplicationState`，从嵌套提升为顶层） |
| `core/virtualization/.../guestapp/ApplicationRegistry.kt` | 新增（记录表 + 生命周期派发） |
| `core/virtualization/.../guestapp/GuestApplicationCreator.kt` | 新增（实例化 / attach / provider / onCreate） |
| `core/virtualization/.../guestapp/GuestApplicationBinder.kt` | 新增（bind 编排 + 两条路径 + 私有步骤） |
| `core/virtualization/.../lifecycle/VirtualApplicationManager.kt` | 重写为门面（1342 → 109 行） |
| `core/virtualization/.../guestapp/startup/GuestDiagnosticsRegistration.kt` | 改 1 行 import（`ApplicationRecord` 换包） |
| `core/virtualization/.../diag/probe/PluginProbes.kt` | 改 1 行 import（同上） |
| `core/virtualization/src/test/.../guestapp/ApplicationRegistryTest.kt` | 新增（R1–R4） |
| `docs/代码镜像/core/virtualization/guestapp/*.md`（4 份）+ `lifecycle/VirtualApplicationManager.md` | 新增（规则 7/9 三件套） |

## 逐文件差异要点

### 门面（`VirtualApplicationManager.kt`）

```diff
-    private val applications = ConcurrentHashMap<String, ApplicationRecord>()
-    fun bindApplication(...): Application? { /* 230 行编排 */ }
-    private fun bindViaFrameworkLoadedApk(...) { /* 175 行 */ }
-    ... 9 个私有步骤 + watchdog + 生命周期派发
+    private val registry = ApplicationRegistry()
+    private val creator = GuestApplicationCreator(registry)
+    private val binder = GuestApplicationBinder(resourceManager, nativeHookBridge, sandboxManager, registry, creator)
+    fun bindApplication(...): Application? = binder.bindApplication(...)
+    fun terminateApplication(instanceId) = registry.terminate(instanceId)
+    ...
```

构造签名（`resourceManager, nativeHookBridge, sandboxManager`）与全部 public API 名保持不变 —— `AppModule.provideVirtualApplicationManager` 与 `VirtualEngine` 都无需改。

### 登记表访问方式的改写（已登记的结构性偏差）

| 旧 | 新 |
| --- | --- |
| `applications[instanceId]` | `registry.get(instanceId)` |
| `applications[instanceId] = record` | `registry.put(record)` |
| `applications.remove(instanceId)` | `registry.remove(instanceId)` |
| `applications.values.firstOrNull { ... }` | `registry.getByApplication(target)` |
| `existing.state != TERMINATED` | `ApplicationRegistry.isReusable(existing.state)` |
| `record.state == RUNNING`（4 处） | `ApplicationRegistry.isRunning(record.state)` |
| `initContentProviders(...)` 等 7 个动作 | 加 `creator.` 前缀 |

## 逻辑未变的证明（规则 10）

用 `tools/tmp/eqcheck2.mjs`（一次性工具，不入库）：提取函数体 → 去注释/字符串/空白 → 折叠全限定名 → **反向还原上表的结构性改写** → 逐字比较。

```
等价 ✓ bindApplication (3907 字符)
等价 ✓ bindViaFrameworkLoadedApk (3108 字符)
等价 ✓ attachBaseContext / disableCheckJniForGuest / initContentProviders
等价 ✓ callApplicationOnCreate / createApplication / buildApplicationInfo
等价 ✓ patchLoadedApkApplication / patchJiaguStubBeforeAttach / installRuntimeLoadCallerFix
等价 ✓ injectGuestPathsIntoLoadedApk / registerBreadcrumbCallbacks / scheduleGuestStackDumps
等价 ✓ scheduleHijackTrace / swapInStockInstrumentation / restoreInstrumentation
等价 ✓ registerGuestRedirections / patchFrameworkDataDir / addToAllApplications
等价 ✓ patchActivityThreadApplication / startWatchdog
等价 ✓ terminateApplication -> terminate (415 字符)
```

`onConfigurationChanged` / `onLowMemory` / `onTrimMemory` / `runningInstanceIds` / `runningCount` / `terminateAll` 的差异只有上表登记的 `isRunning` 抽取与 `instanceIds()` 抽取，已逐行人工核对（见 `docs/代码镜像/.../ApplicationRegistry.md` 偏差登记）。

**`kotlin-lint --deps` 在这个场景会报 108 处假阳性**：它把"新文件引用旧文件 private 名"判成越界，但那些 private 成员（`patchJiaguStubBeforeAttach` 等 6 个）已**就地定义**在新文件里。已核实：`GuestApplicationCreator.kt:148/152/156/207/211` 有对应声明。

## 风险

| 风险 | 评估 |
| --- | --- |
| 漏搬某个私有步骤 → guest bind 静默少一步 | 已用等价性脚本逐个函数核对（22 个函数全绿），且私有成员清单从 `git show HEAD:` 逐个比对 |
| `ApplicationRecord` 换包导致外部引用漏改 | `check-imports.mjs` 通过（228 文件 / 477 类型）；全仓库仅 2 处引用，已改 |
| `creator.` 前缀漏加 | `check-imports` + 编译器（`compile-app` job）会红 |
| 门面删掉 `appContext` 字段 | 该字段原实现只写不读（0 处读取），无行为影响 |

## 回退方案

```powershell
git -C _ref/ShitJumpingVM revert <本次 commit>
# 或只恢复门面与删除新目录：
git -C _ref/ShitJumpingVM checkout HEAD~1 -- core/virtualization/src/main/java/com/nextvm/core/virtualization/guestapp/VirtualApplicationManager.kt
Remove-Item -Recurse _ref/ShitJumpingVM/core/virtualization/src/main/java/com/nextvm/core/virtualization/guestapp
```

## 验证方法

| 层 | 命令 | 判据 |
| --- | --- | --- |
| 静态 | `node tools/lint/kotlin-lint.mjs _ref/ShitJumpingVM/core/virtualization` | 检查通过（96 文件） |
| 静态 | `node tools/lint/check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature` | 228 文件 / 477 类型通过 |
| 静态 | `node tools/lint/check-duplicate-imports.mjs _ref/ShitJumpingVM/core` | 203 文件通过 |
| 等价 | `tools/tmp/eqcheck2.mjs`（见上） | 22 个函数全 `等价 ✓` |
| CI | `module-test.yml`（`ref=baseline-v150`） | `module-test (:core:virtualization)` + `compile-app` 绿；新增 `ApplicationRegistryTest` R1–R4 应出现 |
| 真机 | LAUNCH 一个 guest → `run-as com.nextvm.app cat <instance>/files/breadcrumb-<pid>.log` | 仍有 `bind start` / `bind complete (framework path)` 或 `(legacy path)` |

## 遗留（下一批）

1. ~~`guestapp` → `lifecycle` 的反向依赖~~ → **R-3 已解决**：`GuestBreadcrumb` 下沉 `diag/breadcrumb/`，`WebViewWatch` 进 `webview/`，现在方向是 `guestapp → diag / webview`。
2. **`startWatchdog`（~70 行）仍建议进 `diag/`**：它通过 `registerBreadcrumbCallbacks(startWatchdog = ...)` 挂载，与 bind 编排无耦合。本轮未搬（超出已批准的 3 类范围），记在 `docs/计划/README.md`。
3. **binder 里 v35/v52/v130 的历史长注释**：保留（承载"为什么默认关"的实测依据），移动代码时同步搬。

---

# 第二批：R-3（`lifecycle/` 包消失）

> 2026-12-12，两个提交：**批 A**（5 个非生命周期类归位）+ **批 B**（`GuestBreadcrumb` 下沉 + 门面与 `startup/` 进 `guestapp/`）。
> 规则 23：与 V-4 是同一轮同一主题（"把东西放对位置"），合并进本篇，不另开文档。

## 目标

让包名回答"这是什么"，而不是"它曾经在哪个文件里"：`lifecycle/` 里混着 WebView 修复、进程 SIGKILL、dex 内存转储、只读探针、证据通道 —— 它们都不属于 guest Application 生命周期。

## 映射与文件动作

| 原 | 新 | 动作 |
| --- | --- | --- |
| `lifecycle/DexMemDump.kt` | `diag/dump/DexMemDump.kt` | 移动 |
| `lifecycle/StateProbe.kt` | `diag/probe/StateProbe.kt` | 移动 + 抽出 `DiagSuspendGate` |
| `lifecycle/GuestProcessStopper.kt` | `process/GuestProcessStopper.kt` | 移动（连同 `GuestProcessStopperTest`） |
| `lifecycle/WebViewWarmup.kt`、`WebViewWatch.kt` | `webview/`（新包） | 移动 |
| `lifecycle/GuestBreadcrumb.kt` | `diag/breadcrumb/GuestBreadcrumb.kt` | 移动（35 处引用） |
| `lifecycle/VirtualApplicationManager.kt` | `guestapp/VirtualApplicationManager.kt` | 移动（V-4 后是门面） |
| `lifecycle/startup/*`（10 个） | `guestapp/startup/*` | 移动（+ 7 个测试） |
| `lifecycle/` 包 | — | **删除**（main + test + `docs/代码镜像` 三处目录同时删） |

**顺带收敛**（规则 18.2）：`DiagSuspendGate` 原定义在 `StateProbe.kt` 里，`GuestMemoryDump`（`diag/dump`）会去 import `lifecycle.DiagSuspendGate`；`StateProbe` 移到 `diag/probe` 后，这层依赖会变成 `diag.dump → diag.probe` 的同级耦合。两边共用一把锁 → 抽到 `diag/DiagSuspendGate.kt`。

## 逻辑未变的证明

- 批 A/B 合计 **19 行 diff**（不含重命名）：`git diff --stat` 显示全是 `package` 行与 `import` 行。
- `node tools/lint/check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature` → 229 文件 / 477 类型通过。
- `node tools/lint/kotlin-lint.mjs _ref/ShitJumpingVM/core/virtualization` → 97 文件通过。
- `node tools/lint/check-duplicate-imports.mjs _ref/ShitJumpingVM/core` → 204 文件通过。

## 风险与处置

| 风险 | 处置 |
| --- | --- |
| golden 资源里的栈帧写着旧包名 | **不改**：那是 2026-11 真机采集的原始证据；`BreadcrumbGoldenContractTest` 只按**行首前缀**断言（C1–C12），包名不参与判定 |
| `AppModule.kt`（`app/` 模块）import 门面路径 | 已改；`compile-app` job 会兜住（这是 R-2 踩过的坑：`git add core` 漏了 `app/`） |
| 同包 import 残留 | 全仓库扫描：仅 2 处既存（`SlotStateFacadeTest` / `LaunchIntentSpecTest`），与本轮无关 |
| 镜像文档目录 | `docs/代码镜像/core/virtualization/lifecycle/`（含 `startup/` 10 份）**已整体移动**，目录删除 |

## 验证方法（R-3）

```powershell
node tools/lint/check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature
node tools/lint/kotlin-lint.mjs _ref/ShitJumpingVM/core/virtualization
node tools/release/gh-api.mjs --dispatch module-test.yml main ref="baseline-v150"
```

真机判据同 V-4：`LAUNCH` 后 `breadcrumb-<pid>.log` 仍有 `bind start` → `bind complete (framework path|legacy path)` → `v142-redirect registered rules=` → `guest diagnostics installed` → `v130-watchdog started`（C6/C7 顺序）。

## R-3 之后同轮继续做的两批（批 C / 批 D）

### 批 C：`virtualization/diag` → `virtualization/diagnostics`

理由：`diag` 是缩写，顶级包不允许缩写（§三.1）；且 `core:common` 已有 `com.nextvm.core.common.diagnostics`，同层两个名字会让读者记两套。

| 项 | 内容 |
| --- | --- |
| 代码 | main 21 文件 + test 12 文件目录改名；43 个 `.kt` 的 `package`/`import`/FQN |
| 文档 | `docs/代码镜像/core/virtualization/diag/` → `diagnostics/`（17 份）；17 处 KDoc 路径 |
| 不改 | `diag_channels.tsv`（资源名）、`DiagFiles`/`DiagOutput`/`DiagnosticsHolder`（common 类型）、`is_container_diag_path`（C++ 契约） |
| 顺带 | `ArchitectureTest` 新增 **A4**（`guestapp` 不得依赖门面 `VirtualEngine`） |

### 批 D：`core:services` → `core:systemserviceproxy`

理由：`services` 说不清是"容器自己的服务"还是"系统服务代理层"；这个模块里全是 `VirtualActivityManagerService` / `VirtualPackageManagerService` / `VirtualWindowManager` 这类**系统服务替身**。

| 项 | 内容 |
| --- | --- |
| 模块坐标 | `settings.gradle.kts` 的 `include(":core:systemserviceproxy")` + 4 个 `build.gradle.kts` 的 `project(":core:systemserviceproxy")` |
| 目录 | `core/services/` → `core/systemserviceproxy/`（含 `src/main/java/com/nextvm/core/...` 一层） |
| 包名 | `com.nextvm.core.services` → `com.nextvm.core.systemserviceproxy`（30 个 `.kt`） |
| 命名空间 | `namespace = "com.nextvm.core.systemserviceproxy"` |
| 工具 | `tools/metrics/import-surface.mjs` 的层表、`tools/metrics/module-deps.mjs` 的 `LAYER` 表 |
| CI | `module-test.yml` 里"未补 matrix"注释的模块名 |
| 验证 | `module-deps` 正确识别 15 个模块（`core:systemserviceproxy` 10 996 行） |

### 仍欠的

1. `docs/代码镜像` 缺 `DexMemDump.kt` / `StateProbe.kt` 的镜像文档 → **已补**（`diagnostics/dump/DexMemDump.md`、`diagnostics/probe/StateProbe.md`）。
2. `startWatchdog` 仍建议从 `GuestApplicationBinder` 移到 `diagnostics/` → **已做**（`diagnostics/MainThreadStallWatchdog.kt`，binder 899 → 809 行）。
3. 真机回归：本轮全部是改名，但 `hostname`/栈帧里的类名变了，若之前有按 `at com.nextvm...lifecycle...` 过滤日志的分析脚本，需要同步（仓库内未发现此类脚本）。

---

## 真机验证（2026-12-12，`container-baseline-v150-1a88724.apk` = build-container #256）

> 目的：证明 V-4 拆分 + R-3 四处搬包 + `MainThreadStallWatchdog` 抽取之后，guest bind 链**行为未变**。
> 静态检查与 CI 只能证明"能编译"，不能证明"bind 链完整"。

### 取包与装机

| 步骤 | 命令 / 结果 |
| --- | --- |
| 下载 | `GH_PROXY_MODE=proxy GH_TOKEN_PURPOSE=content node tools/release/gh-api.mjs --asset container-baseline-v150-1a88724.apk dist/container-1a88724.apk` → `saved … (22 910 557 bytes)` |
| 校验 | sha256 `f0865eac…74bcf5` 与 release `digest` 一致 ✓ |
| 装机 | `adb install -r` → `Success`；`versionCode=256`；`MANAGE_EXTERNAL_STORAGE: allow` 未被清掉 |
| 开关快照 | `getprop` 里 `debug.nextvm.*` **全部为空**（= 代码默认，`loadMonitor` 默认开）；`debug.probe.suite` 为空 |

### 判据（guest = `com.sandbox.probe`，instance `com.sandbox.probe_1797003568367`）

`breadcrumb-31425.log`：

| 契约 | 实测行 | 结果 |
| --- | --- | --- |
| C3 元数据先读 | `+68ms v118-provider-fields idx=0 …` < `+75ms bind start …` | ✓ |
| C5 provider 全 attach 才 onCreate | `+159ms provider attachInfo enter` → `+171ms provider ok` → `+171ms Application.onCreate enter` | ✓ |
| C6 onCreate → 重定向 → 诊断 → watchdog | `+172ms onCreate exit ok` → `+200ms v142-redirect registered rules=22` → `+208ms guest diagnostics installed` → `+209ms v130-watchdog started` | ✓ 顺序与 golden 一致 |
| C7 callbacks → bind complete → newActivity | `+210ms engine breadcrumb callbacks registered` → `+210ms bind complete (framework path)` → `+233ms instr newActivity` | ✓ |
| C8 Activity 生命周期 | `+233ms instr newActivity` → `+271ms cb onActivityResumed` | ✓ |
| C9 非豁免 guest 必须 patch datadir | `+207ms v143-datadir pkg=com.sandbox.probe … -> /data/user/0/com.sandbox.probe ; mDataDir -> …` | ✓ |

**hook 基线对照**（`debug-trace.log` / `hook-syms.log`）：

| 指标 | 实测（#256） | 基线（2026-12-01） | 结论 |
| --- | --- | --- | --- |
| `hook stats(+5s)` | `applied=2 slots=17 rules=22` | `applied=2/3` | 一致 |
| `hook stats(+20s)` | `applied=3 slots=29 rules=22` | `applied=3 slots=29` | **完全一致** |
| `hook-syms.log` | `applied=12` + 12 个符号（`open/stat/access/fopen/mkdirat/openat/syscall/mkdir/rename/unlink/__system_property_get/dl_iterate_phdr`） | 同 | 一致 |
| 崩溃 / bind FAILED | 无（`FAILED/SKIP` 命中项都是已知诊断分支：`v79` 反射探测、`v116` 探针无 PluginLoader、`appBase-wr SKIP already-wrapped`） | — | ✓ |

容器 pid `31234`、guest pid `31425` 均存活。

### 结论

**V-4 / R-3 / MainThreadStallWatchdog 对 guest 启动链零影响**：六条契约顺序全对，hook 计数与 2026-12-01 基线逐项相同，`v130-watchdog started` 证明新抽取的对象被成功调用。

### 这一步还顺带纠正了一个流程错误

下载失败时我先怀疑了代理/IP（`ECONNRESET … before secure TLS connection`），实际是**用错了 token**：
`--asset` / `--logs` 属"内容读取"，必须 `GH_TOKEN_PURPOSE=content`（`token.txt` 第 2 行）。
已固化到 `AGENTS.md`、`docs/主题/册-测试与CI.md`（C-d / C-j）、`docs/现状/README.md` §三。

