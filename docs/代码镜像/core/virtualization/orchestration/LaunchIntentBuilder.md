# LaunchIntentBuilder（代码镜像）

> 路径：`core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/LaunchIntentBuilder.kt`
> 核实基准：容器 `baseline-v150` @ P2-3 块 2-b / 2026-12-11

## 职责

把 `LaunchIntentSpec` 的 extras 填进启动 stub 的 `Intent`，并加 `FLAG_ACTIVITY_NEW_TASK`。

**不负责**：决定 extras 内容（`LaunchIntentSpec`）、`startActivity`（在 `launchApp`）。

## 函数

| 签名 | 作用 | 关键点 |
| --- | --- | --- |
| `build(hostPackage, spec): Intent` | 构造 stub 启动 Intent | `setClassName(hostPackage, spec.stubClass)` + `spec.extras()` 逐项填 + `NEW_TASK` |

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **按运行时类型分发 extras** | `is Int` / `is String` 两个分支，其它 `error()` | 中性（当前只有两类；加类型时同步加分支） | `build` 内 `when (v)` |
| **没有单测** | `Intent` 是 Android 类，本模块无 Robolectric | 临时 | 契约由 `LaunchIntentSpecTest` 覆盖；`build` 的映射是 5 行机械代码 |

## 约束与坑

1. **`hostPackage` 必须是容器包名**（`context.packageName`），不是 guest 包名 —— `setClassName` 的组件在宿主 manifest 里。
2. **`FLAG_ACTIVITY_NEW_TASK` 必需**：从非 Activity 上下文（Service/BroadcastReceiver）启动必须带，否则 `startActivity` 抛 `AndroidRuntimeException`。
3. **不要在 `build` 里做 IO 或读状态**：它是纯映射，保持可在任意线程调用。
4. **新增 extra 类型**（如 `Boolean`/`Long`）：同时改 `LaunchIntentSpec.extras()` 与本类的 `when` 分支，并在 `LaunchIntentSpecTest.S1` 补键。
