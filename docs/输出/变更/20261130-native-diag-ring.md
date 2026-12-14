# 变更：抽出有界诊断记录缓冲 `core/diag_ring.h` + 迁移 v148 ring（2026-11-30）

- 触发：用户要求"以可测试性和未来管理、修改为目标拆出实现；文件命名职责清晰；补镜像文档"
- 前置：A（`d_ptr` 归一化）已合入 `baseline-v150`（`81ac427`）

## 一、目标

把 `native-hook.cpp` 里**三处手写环形缓冲的机制**收口成一份可 host 测试的组件，
并**逐行等价**地迁移第一处（v148 connect/DNS 事件），作为后续 FsRecord / JavaIo 两处迁移的模板。

## 二、影响范围

| # | 文件 | 类型 | 内容 |
| --- | --- | --- | --- |
| 1 | `core/hook/src/main/cpp/core/diag_ring.h` | 新增 | `DropNewRing<T,Cap>`（满丢新 + 一次性 drain）、`OverwriteRing<T,Cap>`（取模覆盖）；header-only、零堆分配、只依赖 `<atomic>` |
| 2 | `core/hook/src/main/cpp/native-hook.cpp` | 修改 | v148 ring 的 4 处定义/写入/读取改为 `g_v148_ring`；`#include "core/diag_ring.h"`。循环体、日志文本、`continue` 语义、`CAPPED` 判定**一字未改** |
| 3 | `core/hook/src/test/cpp/diag_ring_test.cpp` | 新增 | 8 组向量：D1 空环 / D2 publish 门控 / D3 满丢新+CAPPED / D4 drain 一次性+跳过未发布 / D5 reset / D6 并发 reserve / O1 取模覆盖顺序 / O2 reset |
| 4 | `.github/workflows/module-test.yml` | 修改 | `cpp-core-test` 增加 `-pthread` 编译 `/tmp/diag_ring_test` 并执行 |
| 5 | `docs/代码镜像/core/hook/cpp/core/diag/diag_ring.md` | 新增 | 四节：职责 / 函数 / 偏差登记 / 约束与坑 + 迁移进度表 |

## 三、为什么按"机制"拆、不按"区块"拆

读代码后修正了初版判断：调试设施**不是连续区块**，而是散布的结构 + 计数器 + 记录函数，
并与 hook 入口紧耦合（例如 v148 ring 的写入点在 `hooked_connect` / `hooked_getaddrinfo` 内部）。
按区块搬会切断 hook 入口（规则 21：E 类入口永不搬），所以**只搬机制、数据与入口原地不动**。

## 四、三种 ring 的关系（回答"是否重复"）

| 通道 | 容量 | 淘汰策略 | 可见性 | 消费方 |
| --- | --- | --- | --- | --- |
| v148 connect/DNS | 512 | **满丢新**（`head` 继续涨 → CAPPED） | per-slot `ready` + release/acquire | `nativeDumpConnectProbe` |
| `FsRecord` | 32 | **取模覆盖** | 调用方持 `g_fs_recent_mu` | `nativeGetFsRecent` |
| `JavaIoRecord` | CAP | **取模覆盖** | 调用方持 `g_java_io_recent_mu` | `JavaIoHooks.nativeGetRecent` |

⇒ **机制重复 3 份、策略不重复**：所以组件里是两个类型而不是一个"万能 ring"，把差异显式化。

## 五、验证

| 层 | 命令 | 判据 |
| --- | --- | --- |
| 本地 | `node tools/tmp/paren-check.mjs …/native-hook.cpp` | ✓ 平衡（4576/1130/518） |
| CI（host） | `module-test` → `cpp-core-test` → `/tmp/diag_ring_test` | `pass=? fail=0`（D1–D6、O1–O2） |
| CI（编译） | `build-container` `ref=baseline-v150` | success，产物含 A + diag_ring |
| 真机 | `suite=all`，探针 `edf2dbe` | 105 项 `ok=100`、零崩溃、`applied=3`；`nativeDumpConnectProbe` 输出格式不变 |

## 六、回退

- 容器：`git -C _ref/ShitJumpingVM revert defbe15`（或 checkout 回 `81ac427`）；
- 主仓库：`git revert <本提交>`（workflow 行 + 镜像文档）；
- 单文件回退：`git checkout 81ac427 -- core/hook/src/main/cpp/native-hook.cpp`。

## 七、后续（本变更不含）

1. 迁移 `FsRecord`（32 槽，取模覆盖）→ `OverwriteRing`，**必须保留调用方持锁**；
2. 迁移 `JavaIoRecord` → 同上；
3. PropTrace 名字表（384，时间窗去重）语义不同，单独立项评估，不硬套 ring；
4. JNI 导出体瘦身（把实现抽成不带 `JNIEnv` 的 `ns_impl_*`），详见调研报告 §JNI 评估。
