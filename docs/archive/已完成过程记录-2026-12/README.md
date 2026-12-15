# 已完成过程记录（2026-12 归档）

> 本目录存放**已完成使命的过程记录**：结论已并入 `docs/主题/` 或 `docs/设计/README.md` 的「已定决策」，
> 原文保留只为追溯推理过程。**引用现行结论请去 `docs/主题/`，不要从这里抄。**

## 归档清单

### 一、过程记录（结论已进主题册/设计决策）

| 文档 | 原位置 | 归档原因 | 现行结论在哪 |
| --- | --- | --- | --- |
| `设计-研判-B态路径错位的三条质问.md` | `docs/设计/` | 研判过程；「B 态路径错位」的三条质问已由 `主题/册-路径沙箱与重定向.md` 的现行结论覆盖 | `docs/主题/册-路径沙箱与重定向.md` |
| `评估-JNI分层与省掉的hook.md` | `docs/设计/` | JNI 分层工作量评估已完成；最终取舍见 `设计/README.md` §二 决策 3/4 | `docs/设计/README.md` §二 |
| `记录-STATUS20261210-归档.md` | `STATUS.md` | STATUS 整体重写（2026-12-15，旧内容停在 12-10）；滚动状态只保留在根 `STATUS.md` | 根 `STATUS.md` |

### 二、镜像文档（2026-12-10 清理：类名已不存在）

这 6 篇的**功能都还在**，但重构后类被合并回宿主文件，镜像文档没有对应代码文件了。
每篇顶部都已写明"已并入哪里"，归档只为保留拆分历史。

| 归档文件 | 原路径 | 现状 |
| --- | --- | --- |
| `镜像-LegacyMessageHandlers.md` | `docs/代码镜像/core/virtualization/engine/` | **已并入 `ActivityThreadHook.kt`**（`handleLegacyLaunchActivity`） |
| `镜像-MainLooperGuard.md` | 同上 | **功能已删除**（代码中无 looper 守卫；**这条能力当前不存在**） |
| `镜像-ProcessKillGuard.md` | 同上 | **已并入 `ActivityThreadHook.kt`**（阻止 guest `System.exit()`） |
| `镜像-TransactionDiagnostics.md` | 同上 | **已并入 `ActivityThreadHook.kt`**（`traceDelivery`） |
| `镜像-CustomerProbes.md` | `docs/代码镜像/core/virtualization/lifecycle/` | **已并入 `LoginProbes.kt` + `GuestDiagnosticsRegistration.kt`** |
| `镜像-GuestPathSetup.md` | 同上 | **已并入 `VirtualApplicationManager.kt`**（`registerGuestRedirections`） |

### 三、留在原位但已改名/加标注的（不在本目录）

| 文档 | 处置 |
| --- | --- |
| `代码镜像/core/hook/PathRedirectRegistry.md` | **已改名** → `PathRuleStore.md`（代码类名同步改过） |
| `代码镜像/core/hook/ProcSpoofing.md` | **原位保留**，顶部标注"`ProcSpoofing.kt` 已不存在，功能在 `core/proc_spoof.{h,cpp}` + `AntiDetectionEngine.kt`" |
| `代码镜像/core/hook/cpp/seccomp.md` | **原位保留**，顶部标注"仓库无 `seccomp.cpp`，实现全在 `native-hook.cpp`" |

## 为什么只归档这两篇（§一）

`docs/设计/` + `docs/架构/` 里另有 5 篇带"讨论/澄清/调查/评估"前缀的过程记录，**但它们仍被 1–5 处引用**，
移动会连带修改引用（成本高于收益）。它们的处置是**留在原位 + 在 `docs/设计/README.md` 标注"过程记录"**。

`docs/架构/01-07` 六篇**不归档**：`docs/架构/README.md` §三 明确把它们定位为"背景资料，结论大体仍有效"。

## 引用前注意

- 归档 ≠ 结论错误。**错误结论**在 `docs/archive/错误结论-*/`，那里每篇都写明"原结论 / 被什么推翻 / 现在看哪里"。
- 本目录的文档**不再更新**；如果发现其中某条结论仍被当作现行依据，请把它挪到 `docs/主题/` 对应册再引用。
