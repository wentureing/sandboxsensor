# 项目状态（STATUS）

> 最后更新：**2026-12-15**（容器分支 `exp/webview-translate` @ `a232166`；探针 `313d2ac`）
> 本文件只回答「当前状态」；文档怎么找见 `docs/README.md`；**规则/流程见 `AGENTS.md`**；
> 被推翻的结论见 `docs/archive/`（引用任何结论前先对照）。
> 旧 STATUS（2026-12-10 快照）已归档：`docs/archive/已完成过程记录-2026-12/记录-STATUS20261210-归档.md`。

---

## 0. 一句话现状

**主线 = 容器 Java/Binder 层与路径系统**（12-13～12-15）：

- **native 目录化**：`native-hook.cpp` 8543 → 1599 行，`core/ bridge/ hooks/ install/ procspoof/ path/ seccomp/ javaio/ diag/ core/ log.h`；镜像文档 51 篇。
- **路径系统 PathGateway**：`core/path/gateway.{h,cpp}`（normalize → terminal 根 PASS → hidden 子树 DENY → 规则 MAP → 越界 DENY）；
  via B 态 `vsandbox` 双前缀已消失、javaIo `translated=0`、用户确认**离线页面恢复**。
- **javaIo 修复**：`Linux.remove/chmod/link/symlink/readlink`、`UnixFileSystem.setPermission0/getSpace0`；observe-only 守卫；
  `debug.nextvm.libTranslate=1` 运行时开关。
- **包代理拆分（设计 `docs/设计/设计-包代理职责拆分与跨包白名单-20261215.md`）**：
  S1–S3 每 guest `package-config.json` 白名单 + 跨包启动门；S4a `PmTracer`、S4b `GmsPackagePolicy`、S4c `PackageInfoFactory`；
  `PackageManagerProxy` 822 → 455 行；**剩 S4d `PackageListPolicy`**。
- **探针**：W40（合成 dataDir 可读性）/ W41（javaIo 缺陷面）/ W42（delete/chmod/symlink/readlink/link/space）/
  W43 绘制链 / W44 窗口几何 / **W45 包白名单 + 跨包启动门**（独立 Activity `ProbePackageActivity`，`w45-result.txt`）。
- **deepseek 启动崩溃**：转为「跨包可见性缺失（`getPackageInfo("com.tencent.mm")` 被 PMProxy 隐藏）→ 白名单可配置」；
  待真机用 `visibleHostPackages=["com.tencent.mm"]` 复测。
- **CI**：`module-test` 已合并为**单 job `build-and-test`**（Gradle `--parallel`，一次缓存 restore 直供全部模块）；
  ⚠️ 修正旧默认 `modules` 只含 4 个模块导致的 4 个模块「空跑假绿」——现默认全部 8 个模块。

**下一步（手头）**：S4d `PackageListPolicy` → 真机安装 `container #282` / `probe #116` → 跑 W45（容器/宿主对照）→
deepseek 白名单复测 → 路径系统收尾（旧 `is_path_hidden(HiddenSet,…)` 清理、`readlink` 返回形态延后）→ 日志系统重构（排在主线后）。

**已知未闭环**：
- `link` 返回 `EACCES`（宿主同样 → 平台行为，非缺陷）；
- NIO2 仅骨架（`javaio/nio2_hooks.cpp`，未注册）；
- 多实例、跨进程文件选择器、WebView `file://` MIME：见 `docs/现状/README.md`。

---

## 1. 版本与设备

| 项 | 值 |
| --- | --- |
| 测试设备 | `10AFA8169Z0039G`（vivo V2463A / Android 15 / arm64-v8a / PAGESIZE=4096） |
| 容器代码 | `wentureing/ShitJumpingVM` 分支 **`exp/webview-translate`** @ **`a232166`** |
| 探针代码 | 主仓库 main @ **`313d2ac`**（`ProbeRunner` 静态 **108 项** + W43/W44/W45 独立 Activity） |
| 最新 CI | `module-test #199` ✅（单 job `build-and-test`）、`build-container #282` ✅、`build-probe #116` ✅ |
| 设备开关 | `debug.nextvm.javaIo=1`、`debug.nextvm.libTranslate=1`（已恢复开启；探针项判读须带开关状态） |
| 设备包（待装新产物） | 旧：`container-exp_webview-translate-3fdca8e.apk` / `probe-main-0746af7-arm64-v8a.apk` |
| 签名 | 固定 keystore（`apksigner` SHA-256 校验）；`install -r` 覆盖 |
| 工具链 | Gradle 8.9 / NDK 27.1.12297006 / CMake 3.22.1 / compileSdk 35 |

> 口径：asset 名取**容器仓库 HEAD**（`container-<branch>-<容器sha>.apk`）；APK 内 `versionName` 取主仓库 `GITHUB_SHA`——不一致正常。

---

## 2. 能力状态

**权威入口**：`docs/现状/README.md`「能力生效状态」+ `docs/现状/容器能力清单与回归方法.md`（14 项）。

| 能力 | 状态 |
| --- | --- |
| Binder 代理 / `VirtualContext` 路径改写 / native GOT patch | ✅ |
| guest 路径重定向 + **PathGateway**（terminal 根 / hidden 子树 / alias 族） | ✅（12-15） |
| Java 层 I/O 重定向（`debug.nextvm.javaIo`，当前设备 =1） | ✅ 开关可切；W40–W42 通过 |
| 包白名单 `<guest files>/package-config.json` + 可见性策略 | ✅ 代码与 `module-test` 通过（12-15）；**真机 W45 待跑** |
| 跨包启动门（宿主用户安装包白名单外 → ANFE） | ✅ 代码通过；**真机 W45 待跑** |
| 路径欺骗豁免（via 零欺骗、仍隔离） | ✅ |
| 合成路径「族根」翻译（ROOT_FORM，Java+C++） | ✅ |
| process slot 观测 / 会话复用 / 按 task 清理 | ✅ |
| 三维归属（task / 进程 / 栈顶分开记） | ✅ |
| 注入契约可观测 + CI 静态检查（`check-injection-points`） | ✅ |
| 跨 guest 回调（`startActivityForResult`，X3） | ✅ |
| 容器自检（8 项 × 双进程）/ 诊断通道 | ✅ |
| 实例停止（STOP，真杀进程） | ✅ |
| 启动链顺序断言（C1–C12 × 8 样本） | ✅ |
| native 关键过程插桩 + 基线 | ✅ |
| WebView `file://` MIME | ❌ |
| 跨进程文件选择器 / NIO / 多实例 / 反检测接线 | ❌ / ⏸ |

---

## 3. 未决问题 / 下一步

| # | 问题 | 现状 / 下一步 |
| --- | --- | --- |
| 0 | **实机验证（最优先）** | 装 `container #282` + `probe #116` → W45（容器/宿主对照）→ deepseek 白名单复测 |
| 1 | **S4d `PackageListPolicy`** | 拆 `PackageManagerProxy` 最后一块（installed/uid/权限查询）；目标 ≤ ~250 行 |
| 2 | **路径系统收尾** | 删旧 `path_rules::is_path_hidden(HiddenSet,…)`（无生产调用）；`libTranslate=1` 下 W40 验证 libmonochrome 翻译对 W2 的影响 |
| 3 | **日志系统重构** | 排在主线之后；先 release 产物残留实测；统一门面 + inline/lambda 懒求值 |
| 4 | **`readlink` 返回形态** | 不紧急（排在路径重构后） |
| 5 | **探针 W45 未进 ProbeRunner golden** | 与 W43/W44 相同（独立 Activity），`check-probe-ids` 保持 108 项 |
| 6 | **deepseek** | 需 `com.tencent.mm` 写入 deepseek 实例 `visibleHostPackages` 复测 |
| 7 | WebView MIME / 多实例 / 跨进程文件选择器 | 见 `docs/现状/README.md`（未解决/暂缓） |
| 8 | `native-hook.cpp` 收口 / 契约测试 | 见 `docs/计划/README.md` |

---

## 4. CI（以 `.github/workflows/*.yml` 为准）

| 目标 | 命令 |
| --- | --- |
| 探针 APK | `node tools/release/gh-api.mjs --dispatch probe-build.yml main` |
| 容器 APK | `node tools/release/gh-api.mjs --dispatch container-build.yml main ref="exp/webview-translate"` |
| 模块单测/编译 | `node tools/release/gh-api.mjs --dispatch module-test.yml main ref="exp/webview-translate"`（`modules`/`test_filter`/`compile_app` 可选） |
| native 语法 | `node tools/release/gh-api.mjs --dispatch native-syntax.yml main ref="exp/webview-translate"` |

- `push` 不触发任何编译；**可以并行 dispatch**（各 workflow 的 concurrency 含 `run_id`、不互相取消）；
- `module-test` = **单 job `build-and-test`**（一次缓存 restore + Gradle `--parallel` + 全模块 + `:app` 编译）；
- 产物走 **Release asset**（tag `apk-latest`），命名 `container-<branch>-<容器sha>.apk` / `probe-<branch>-<sha>-<abi>.apk`；
- 取日志/内容：`GH_TOKEN_PURPOSE=content`（`token.txt` 第 2 行）；**CI 未完成也可直接读 API/内容，不必等 artifacts**；
- 代理（12450）可能随机一段时间异常：失败按有限次数重试，仍不通就提醒用户调整，不要死磕。

---

## 5. 文档导航

| 想了解 | 去哪 |
| --- | --- |
| 文档总索引 / 写作约定 | `docs/README.md` |
| **项目规则与流程**（门禁/拆分/文档/CI 口径） | `AGENTS.md` |
| **接下来做什么**（滚动更新） | `docs/计划/README.md` |
| 系统怎么运作 | `docs/架构/README.md` |
| 为什么这么设计 | `docs/设计/README.md` |
| 现在什么生效 | `docs/现状/README.md`、`docs/现状/容器能力清单与回归方法.md` |
| 做过什么/证据 | `docs/输出/`（记录/变更/调研/操作） |
| 单轮开发测试流程 | `docs/输出/操作/操作-单轮开发测试流程.md` |
| 每文件职责/偏差/坑 | `docs/代码镜像/<同路径>.md` |
| 哪些结论是错的 | `docs/archive/错误结论-2026-12/README.md` |

---

## 6. 排查第一站

1. guest 行为异常但没崩溃/没栈 → `GuestBreadcrumb`（`<沙箱>/files/breadcrumb-<pid>.log`，tag `BootCrumb`）；
2. 判是否「早期窗口」（`docs/架构/架构-就绪依赖与早期窗口.md`）；
3. native 相关 → `files/debug-trace.log` 的 `[Dbg/native]`；
4. 最后才看探针 P/N/W 系列与 native 栈；
5. **干净安装后不要用 logcat 判定** —— 读 `files/checks.log` / `files/debug-trace.log`。
