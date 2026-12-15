# 册：测试与 CI（2026-11-27）

> ⚠️ **本文 2026-11-27 复核，此后容器经历 P1–P4 大规模重构**（`InstanceRuntimeRegistry` 成为唯一真相、
> `SlotLeaseRegistry` 删除、6 个职责类拆出）。引用本文结论前，先对照 `册-进程与slot.md` §零（当前实现结构）。

- **时效**：2026-11-27 复核；**2026-12-15 更新**（`module-test` 合并为单 job `build-and-test` + Gradle `--parallel`；
  探针 108 项；CI 可并行以 workflow 为准）。触发复核：① CI job/门禁调整 ② 新增测试层（host/instrumentation）③ 签名或缓存策略变化
- **可信度**：A=实测（CI run）/ B=代码级
- **替代**：集中 `计划-CI并行与耗时优化.md`、`计划-黄金测试与覆盖率提升.md`、`设计/设计-拆分标准流程.md`、
  `设计/设计-重构行为等价性验证.md`、`设计/设计-调试插桩开销评估.md`、`设计/设计-技术路线对比.md`（测试部分）的结论；原文保留
- 一句话（2026-12-15）：**门禁 = 毫秒级静态 → `native-syntax`（NDK 全量 `-fsyntax-only`，<1 分钟）→ `container-build`；按需 `module-test`（`cpp-core-test` host C++ 向量 + **单 job `build-and-test`**（Gradle `--parallel`，默认 8 模块 + `:app` 编译））→ 真机探针**；CI **仍只有手动 `workflow_dispatch`**，**可并行 dispatch**（各 workflow 的 `concurrency` 含 `run_id`、不互相取消；以 workflow 文件为准）

---

## 一、测试分层（能证什么 / 不能证什么）

| 层 | 跑什么 | 能证明 | 不能证明 |
| --- | --- | --- | --- |
| **纯 JVM**（JUnit + golden TSV） | `BreadcrumbGoldenContractTest`（8×C1–C12）、`PathGoldenTest`、`PathWhitelistEffectTest`、lib/path 向量测试 | 纯函数逻辑、顺序/计数/分支存在性 | "是否真的挂上了" |
| **host C++**（`cpp-core-test`） | `path_rules` / `path_pattern` / `path_spoof` / `lib_filter` + golden TSV | 纯逻辑（可 host 编译部分） | Android 运行时行为 |
| **Robolectric** | 部分 Kotlin 测试 | Android API 交互分支 | native / IPC / 真实 WebView / 进程顺序 |
| **真机探针**（`probe/`） | **108 项**（J/N/P/F/D/H/X 系列）+ 独立 Activity W43/W44/W45（`w43-result.txt`/`w45-result.txt`） | 端到端真实生效 | 定位到具体环节（除非有分步日志） |
| **真机自检**（SELF_CHECK S1–S8） | 容器动作可行性 | 容器侧链路 | guest 视角一致性 |

> **一句话**：探针通过 ≠ 应用可用（v141 案例）。三层都要有。

---

## 二、CI 门禁（顺序与判据）

| 层 | 命令 | 判据 |
| --- | --- | --- |
| **T0 静态**（毫秒） | `kotlin-lint` / `check-imports`（跨模块）/ `check-duplicate-imports` / `check-test-fn-names` / `check-diag-channels` / `check-probe-ids` / **`check-injection-points`** / **`check-golden-contract`** / `check-jni-contract`（改 native 时）/ `check-hook-tables`（改 hook 表时）/ `verify-deleted-suffix --strict` | 全过 |
| **T1 等价** | `check-refactor-equivalence --old-file --old-fn --new-file --new-fn` | 等价 ✓ 或偏差已登记 |
| **T2/T3** | `module-test.yml`（单 job `build-and-test`：一次缓存 restore + Gradle `--parallel`，默认 8 模块 + `:app` 编译；另有 `cpp-core-test` + `detekt-deadcode`） | 绿 + `tests>0`（每个模块的测试目录都必须非空） |
| **T4 真机** | 能力清单至少 5 项（探针 diag / stackdump / 宿主写入 / 豁免名单 / breadcrumb 尾部） | 全过 |
| 容器编译 | `container-build.yml` | 绿（native/CMake 门禁） |
| **语法门**（2026-12-14 新增） | `native-syntax.yml`（NDK `aarch64-linux-android26-clang++ -std=c++17 -fsyntax-only` 全量 `core/hook/src/main/cpp/**/*.cpp`，48–50 个） | 全过（缓存命中 <1 分钟）→ **再 dispatch `container-build`**；本地等价：`node tools/lint/check-cpp-includes.mjs`（引号 include + CMake 覆盖） |

### 2.1 golden 契约检查（2026-12-10 新增）

**真机采集在本地，CI 不需要设备**：

| 段 | 在哪 | 命令 |
| --- | --- | --- |
| 采集 | 本地真机 | `node tools/golden/collect-device-golden.mjs --out docs/现状/golden/<sha>.txt` |
| 断言 | CI `fast-checks` | `node tools/lint/check-golden-contract.mjs` |

**三档判据（核心：不同也可能是改进，不能轻易断言失败）**：

| 档 | 判据 | CI 行为 |
| --- | --- | --- |
| **1 缺失** | 契约行整条找不到 | **失败**（真回归） |
| **2 字段变化** | 契约在、关键字段变了 | **只警告 + 打印实际行**，退出码 0 |
| **3 数量变化** | 同一契约出现次数变了 | 不判定 |

`--strict` 才把第 2 档当失败（仅在人工确认"这次变化不是改进"时用）。

**12 条契约**：`hook.bind-begin` / `bind-stubAllocator` / `bind-onGuestStarted` / `rewritten.cross-guest` /
`rewritten.result-code0` / `not-rewritten.self-start` / `guest-start-result` / `guest-started` /
`adopt-scan` / `adopted-orphan` / `task.shared-note` / `reconcile.clean`

**为什么不做逐行 diff**：`tasks=N` / `numActivities=M` / task 排序**天然随历史残留变化**，
逐行 diff 永远不为空（`baseline-77bf414` 与 `507e49f` 两版实测）⇒ 只钉契约，不钉统计量。

---

## 三、CI 纪律（硬约束）

| 规则 | 内容 |
| --- | --- |
| **手动 dispatch** | 五个 workflow（`container-build` / `probe-build` / `module-test` / `native-syntax` / `golden-from-baseline`）**只有** `workflow_dispatch`；`push` 不触发任何编译 |
| **可并行（2026-12-14 改；2026-12-15 确认）** | `concurrency.group` 纳入 `${{ github.run_id }}` + `cancel-in-progress: false` ⇒ **多次 dispatch 互不取消、不排队**（旧行为 `cancel-in-progress: true` 曾让 #266 被 #267 取消）；**是否并行以 workflow 文件为准**，不再约束「一次一个」 |
| **先测后编** | 容器改动：`push` → `native-syntax.yml` 绿 → `container-build.yml`（容器编译跑在"已被测试 CI 证明的小版本"上，允许小版本滞后交替） |
| **显式指定** | 触发时写清 workflow 文件（`probe-build.yml` / `container-build.yml` / `module-test.yml` / `native-syntax.yml`） |
| **不等结果** | 触发后继续下一步，稍后单独查（容器 3–5 分钟、探针 2–3 分钟）；**结果没全也可看已有部分**；**CI 未完成时允许直接读 API 内容**（jobs / logs / 文本），不必等 artifacts |
| **假绿守卫（2026-12-15）** | 单 job `build-and-test` 对**每个模块**校验测试目录存在且 `tests > 0`；默认 `modules` 已补齐为全部 8 个模块（旧默认 4 模块曾导致 4 个模块空跑假绿）；`:app` 编译与测试在同一条 Gradle 命令里 |
| **产物格式** | 必须 `.apk`，走 Release asset（`apk-latest`），不用 artifact（会被 zip） |
| **签名固定** | `Cache debug keystore`（key `android-debug-keystore-v1`）；漂移会导致 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`（会连带清 appops 与沙箱数据） |

### 3.1 取 CI 结果的正确顺序（2026-12-06 用户明确）

> **`--artifact <id>` 是 CI 未完成时的首选**，不要等 run 结束。
> （2026-12-15 补充：也可**直接读 API 返回的内容** —— `gh-api.mjs "/repos/.../actions/jobs/<job-id>/logs"` 在 job 完成/进行中取文本；
> 没有 artifact 时不要卡等，读已有内容即可。）

| 场景 | 用什么 | 为什么 |
| --- | --- | --- |
| **run 还在跑，只想看某个 job 的报告** | **`node tools/release/gh-api.mjs --artifact <artifact-id> <out>`** ✅ **首选** | **job 的 artifact 一旦上传就立即可下**（实测 detekt job 完成 → 40051 字节 1 秒拿到） |
| run 已全部结束、要看完整日志 | `node tools/release/gh-api.mjs --logs <run-id> <out>` | GitHub 只在**整个 run 结束**后才打包日志；run 未完成时这个接口 **404** |
| 只知道 run id，不知道 artifact id | `gh-api.mjs "/repos/wentureing/sandboxsensor/actions/runs/<run-id>/artifacts"` | 拿 artifact 列表（含 `id` / `size_in_bytes` / `digest`） |

**完整性校验**：`--artifact` 下载后会**打印 sha256**，可直接和 Actions 页面上的 `Digest` 对照
（实测与页面值**逐字相同**：`89a44ce5ab23c3806384cbd01d2c26766102afa03d4ac250f4af32a27f506234`）。

### 3.2 「快速检查」统一打包成一个 artifact（2026-12-06）

`cpp-core-test` 里的 lizard / jscpd / 同名函数 / cppcheck 都是**秒级纯报告**，
但输出原本散落在 7 个 step 的日志里，翻起来费劲。

**现状**：所有这类输出都通过 `tee -a /tmp/fast-checks/all.txt` 落盘，
末尾 `Upload fast-checks report` 步骤一次性上传为 **`fast-checks-report`**。
**⇒ 一条 `--artifact <id>` 就能拿到全部快速检查的结论。**

| artifact | 来源 job | 内容 |
| --- | --- | --- |
| **`fast-checks-report`** | `cpp-core-test` | lizard（C++/Kotlin/探针）+ jscpd（strict/weak）+ 同名函数 + cppcheck |
| **`detekt-report`** | `detekt-deadcode` | 未使用的 private 成员 / 参数 / 属性 / import |
| `module-test-results` | `module-test` | 单测 HTML 报告 |

### 3.3 Release 资产清理

```powershell
# 干跑（只列不删）
node tools/release/gh-clean-release.mjs --older-than 2
# 真删
node tools/release/gh-clean-release.mjs --older-than 2 --apply
```

**2026-12-06 首次执行**：81 个 asset → 删 53 个（全部 >2 天）→ **释放 893.9 MB**（1355.2 → 461.3 MB）。

---

## 四、现行结论 / 已知问题

| # | 结论 | 等级 |
| --- | --- | --- |
| **C-a** | 容器代码在独立仓库（`wentureing/ShitJumpingVM`），主仓库 CI 通过 `actions/checkout` 拉它 ⇒ **主仓库 push 与容器代码无关**，容器永远手动 | A |
| **C-b** | `:app`/`:feature` 的类型错误曾两次漏到 `container-build`（5 分钟）→ 现在由单 job `build-and-test` 的 `:app:compileDebugKotlin` 覆盖（旧 `compile-app` job 已并入） | A |
| **C-c** | `cpp-core-test` 只编 2–4 个 TU，秒级；不新增 workflow（挂在 module-test 里） | A |
| **C-d** | 下载 Release asset **必须用浏览器式 URL**（`github.com/.../releases/download/...`）+ **content token**；API asset 路径实测 90s 内只下 4MiB（风控/限速） | A |
| **C-e** | 代理 `127.0.0.1:12450` 与直连**都可用**（实测各 4 次 API 调用均 HTTP 200，直连更快 ~1.0s vs 1.4–2.6s） | A |
| **C-f** | `push-https.ps1` 在 token.txt 改多 PAT 后**必 401**（旧版 `Get-Content -Raw` 把两行拼成一个 token + RepoRoot 少一层）→ 已修 | A |
| **C-g** | **`--logs` 在 run 未完成时 404**；查单 job 产物必须用 **`--artifact`**（job 一上传就能下） | A |
| **C-h** | **jscpd 任何模式（strict/weak）都抓不到"同名不同实现"** —— 它要求 token 序列结构相同，而 6 份 `isVirtualPackage` 结构各异；能抓的是 **lizard 的函数清单聚合** | A |
| **C-i** | **detekt 抓不到 public 的 0 调用**（需全仓调用图）→ 那类靠 **`@Deprecated` + 编译器警告**（编译器做全仓解析，最准） | A |
| **C-j** | **`--asset` / `--logs` 必须用 `GH_TOKEN_PURPOSE=content`**（`token.txt` 第 2 行）。用默认的第 1 行做内容读取会报 `ECONNRESET … before secure TLS connection established`（2026-12-12 实测：换 content token 后同一 URL 一次成功 22 910 557 B）。**不是代理坏、不是 IP 被封** | A |
| **C-k** | **2026-12-15**：`module-test` 合并为单 job `build-and-test`（一次 restore + Gradle `--parallel`）；旧 `cache-warm`/`compile-app`/matrix 已删 | A |
| **C-l** | **代理可能随机一段时间异常**（ECONNRESET/ECONNREFUSED/TLS 断开）：有限次重试后**提醒用户调整**，不要无限重试 | A |

### C-j 的操作口径（2026-12-12）

`token.txt` 两行、两个 PAT 各 5000/h，用途分开（避免互相挤占配额）：

| 行 | `GH_TOKEN_PURPOSE` | 用途 |
| --- | --- | --- |
| 第 1 行 | `default`（默认） | 常规 API：`runs` / `--jobs` / `--dispatch` / release **元数据** |
| **第 2 行** | **`content`** | **内容读取：`--asset` 下 APK、`--logs` 下日志** |

```powershell
# 下 APK
$env:GH_PROXY_MODE='proxy'; $env:GH_TOKEN_PURPOSE='content'
node tools/release/gh-api.mjs --asset container-baseline-v150-<sha>.apk dist/c.apk

# 下日志
$env:GH_PROXY_MODE='proxy'; $env:GH_TOKEN_PURPOSE='content'
node tools/release/gh-api.mjs --logs <run-id> probe-reports/run-logs.zip
```

覆盖顺序：`GH_TOKEN_N=<N>`（1-based）> `GH_TOKEN_PURPOSE` > 默认第 1 行。

**两个 token 互为后备**（2026-12-12 实测二次）：同一条 `runs?per_page=3` 查询，

- `GH_TOKEN_PURPOSE=default`（第 1 行）→ `ECONNRESET … before secure TLS connection`
- `GH_TOKEN_PURPOSE=content`（第 2 行）→ **HTTP 200**

⇒ 撞 `ECONNRESET` 时先**换另一行的 token** 重试（`GH_TOKEN_N=2` / `GH_TOKEN_N=1`），再怀疑网络。
两行各 5000/h，互不挤占配额；长时间跑 CI 查询 + 下载，很容易把某一行用光。

**误判提醒**：报 `ECONNRESET / TLS 握手前被断开` 时，先查 token 用途，**不要**先怀疑代理或 IP 限流
（2026-12-12 就是这样绕了一圈：先测代理端口是通的，然后才按 token 用途重试成功）。

---

## 五、待确认 / 可能错

| # | 事项 |
| --- | --- |
| 1 | `module-test` 单跑一个模块时，其余三个 job 会跳过 `Compile/Run/Assert`（条件步骤）——这会让"全绿"看起来像"全测过"（守卫已修 `Show diagnostics sequence` 的误报） |
| 2 | 缓存键固定（`CACHE_EPOCH`）——升 epoch 会让首轮变慢，但旧 epoch 缓存无人回收（`--delete-cache` 手动） |
| 3 | 两个 workflow 并行时共用 Gradle/Android SDK 缓存键，可能"缓存保存失败"（不影响结果） |
| 4 | `check-hook-coverage.mjs` 依赖本地 AOSP 源码副本（`tools/tmp/libcore-src`），干净环境会跳过 |

---

## 六、原始文档索引

| 文档 | 用途 |
| --- | --- |
| `计划/计划-CI并行与耗时优化.md` | 耗时分析与方案（未实施） |
| `计划/计划-黄金测试与覆盖率提升.md` | golden 与覆盖率计划 |
| `设计/设计-拆分标准流程.md` | 拆分四件套（代码/测试/镜像文档/真机判据） |
| `设计/设计-重构行为等价性验证.md` | 等价性检查方法与已知的结构性允许偏差 |
| `设计/设计-调试插桩开销评估.md` | 插桩成本门槛 |
| `架构/架构-C++测试夹具设计.md` | host 测试设计（S1 落地 / S4 暂停） |
| `主题/册-探针与测试体系.md` | 探针 108 项与三套体系（互补） |
