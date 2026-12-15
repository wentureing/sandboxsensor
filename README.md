# sandboxsensor

**主仓库**：探针 APK（`probe/`）+ 文档（`docs/`）+ **全部 CI**（`.github/workflows/`）。

- 容器骨架在另一个仓库：[`wentureing/ShitJumpingVM`](https://github.com/wentureing/ShitJumpingVM)；
  本地参考副本 `_ref/ShitJumpingVM`（已 gitignore，仅作代码阅读/拆分来源）。
- 当前容器工作分支：**`exp/webview-translate`**（`STATUS.md` 有最新 sha）。

## 先看哪两份

| 你想知道 | 看 |
| --- | --- |
| **当前状态**（版本/能力/下一步/CI 命令） | **`STATUS.md`** |
| **规则与流程**（拆分判据、镜像文档、门禁、CI 口径、变更流程） | **`AGENTS.md`** |
| 接下来做什么（滚动更新） | `docs/计划/README.md` |
| 文档怎么找 | `docs/README.md` |

## 目录

```
.
├── STATUS.md              当前状态（唯一入口）
├── AGENTS.md              项目约定（规则 1–25）
├── README.md              本文件
├── docs/                  见 docs/README.md
│   ├── 主题/              9 篇主题册（日常首选）
│   ├── 计划/              要做什么、什么顺序（滚动更新）
│   ├── 架构/              怎么运作
│   ├── 设计/              为什么这么选
│   ├── 现状/              现在什么生效
│   ├── 输出/              记录 / 变更 / 调研 / 操作
│   ├── 代码镜像/          与代码同路径的一文件一文档（规则 7）
│   └── archive/           错误结论 + 已完成计划/记录
├── probe/                 探针 APK（com.sandbox.probe）
├── tools/                 gh-api.mjs（CI 交互）/ lint / device / probe 等
├── _ref/                  容器仓库参考副本（gitignore）
└── .github/workflows/     5 个 workflow（见下表）
```

## CI（全部手动 `workflow_dispatch`；**以 workflow 文件为准**）

| workflow | 作用 |
| --- | --- |
| `native-syntax.yml` | NDK `clang++ -fsyntax-only` 检查 `core/hook/src/main/cpp` 全部 `.cpp` |
| `container-build.yml` | 容器 APK（`:app:assembleDebug`）+ 固定签名校验 + `:core:sandbox` 单测 |
| `probe-build.yml` | 探针 APK（`probe/`） |
| `module-test.yml` | 单 job `build-and-test`：一次缓存 restore + Gradle `--parallel`（全部 8 模块 + `:app` 编译）；另有 `cpp-core-test`（host C++ 向量 + fast-checks）、`detekt-deadcode` |
| `golden-from-baseline.yml` | 由基线重新生成 golden |

```powershell
# 触发（可并行；各 workflow 的 concurrency group 含 run_id、不互相取消）
node tools/release/gh-api.mjs --dispatch native-syntax.yml main ref="exp/webview-translate"
node tools/release/gh-api.mjs --dispatch container-build.yml main ref="exp/webview-translate"
node tools/release/gh-api.mjs --dispatch probe-build.yml main
node tools/release/gh-api.mjs --dispatch module-test.yml main ref="exp/webview-translate"

# 看状态 / 读日志 / 下产物（读日志/产物用 content token：token.txt 第 2 行）
node tools/release/gh-api.mjs "/repos/wentureing/sandboxsensor/actions/runs?per_page=5"
$env:GH_TOKEN_PURPOSE='content'
node tools/release/gh-api.mjs --asset container-exp_webview-translate-<sha>.apk dist/c.apk
```

- `push` 不触发任何编译。
- 产物走 **Release asset**（tag `apk-latest`），命名 `container-<branch>-<容器sha>.apk` / `probe-<branch>-<sha>-<abi>.apk`。
- **CI 未完成也允许直接读内容**（API 返回的文本），不必等 artifacts 打包完成。
- 代理（`127.0.0.1:12450`）可能随机一段时间异常：失败有限次重试后**提醒用户调整**，不要死磕。

## 本地静态检查（提交前，毫秒级）

```powershell
node tools/lint/kotlin-lint.mjs <目录或文件>
node tools/lint/check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature
node tools/lint/check-probe-ids.mjs
node tools/lint/check-diag-channels.mjs _ref/ShitJumpingVM
node tools/lint/check-hook-tables.mjs --repo _ref/ShitJumpingVM
```

测试与重型工具一律在 CI 跑（见 `AGENTS.md`「测试与工具：全部放在 CI」）。
