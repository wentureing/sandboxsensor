# 变更：R2′-2 —— `secNeoLoadProbe` 从 VAM 外移（2026-12-04）

## 目标

把 `VirtualApplicationManager` 里 474 行（CCN 40）的 secneo 加固调查代码搬到
`diag/probe/SecNeoLoadProbe.kt`，并加 `DebugFlags` 开关（**默认关**）。
VAM 从 1 760 行降到 **1 274 行**（-27%），且符合规则 14「VAM 里不再放探针」。

## 影响范围

| 文件 | 类型 | 变化 |
| --- | --- | --- |
| `core/virtualization/.../diag/probe/SecNeoLoadProbe.kt` | **新增** | 501 行（474 行函数体 + package/imports/object 包装） |
| `core/virtualization/.../lifecycle/VirtualApplicationManager.kt` | 修改 | 删 486 行（KDoc + 函数）、改 1 处调用点（+4 行）、+2 import；1 760 → 1 274 行 |
| `core/common/.../DebugFlags.kt` | 修改 | +14 行：新增 `SEC_NEO_PROBE = "secNeoProbe"` 常量 + KDoc |
| `docs/代码镜像/core/virtualization/diag/probe/SecNeoLoadProbe.md` | **新增** | 镜像文档（职责/函数/5 条偏差/7 条约束） |

## 逐文件 diff 预览

### 1. VAM 的调用点

```diff
             GuestBreadcrumb.log("framework bind identity " + loadedApkWitness(loadedApk))
-            secNeoLoadProbe(packageName, loadedApk, guestClassLoader)
+            // secneo 加固调查（v53–v63）：默认关。开法 setprop debug.nextvm.secNeoProbe 1
+            if (DebugFlags.isOn(DebugFlags.SEC_NEO_PROBE, false)) {
+                SecNeoLoadProbe.run(packageName, loadedApk, guestClassLoader)
+            }
```

### 2. VAM 的 import

```diff
+import com.nextvm.core.common.DebugFlags
 import com.nextvm.core.common.diagnostics.DiagFiles
...
 import com.nextvm.core.virtualization.diag.probe.PluginProbes
+import com.nextvm.core.virtualization.diag.probe.SecNeoLoadProbe
```

### 3. 新文件的结构

```kotlin
package com.nextvm.core.virtualization.diag.probe

// 注意：本文件是「secneo 加固调查」的沉淀（v53–v63），注释保留的是当时的调查记录，
// 不要按普通代码精简（见 docs/代码镜像/.../SecNeoLoadProbe.md）。

import com.nextvm.core.hook.NativeHookBridge
import com.nextvm.core.virtualization.diag.dump.MapsSnapshot
import com.nextvm.core.virtualization.diag.dump.RealSnap
import com.nextvm.core.virtualization.lifecycle.GuestBreadcrumb

object SecNeoLoadProbe {
    /** v53 diagnostic probe: ... */
    fun run(packageName: String, loadedApk: Any, guestClassLoader: ClassLoader) {
        // 原 474 行函数体，逐字搬移
    }
}
```

**搬移方式**：机械提取原文件的 1275–1760 行（KDoc 起 → 函数结束），
统一减 4 空格缩进后包进 `object`，`private fun secNeoLoadProbe(` → `fun run(`。
**函数体逐字未改**（规则 10：纯搬迁）。

## 风险

| 风险 | 评估 | 缓解 |
| --- | --- | --- |
| 搬移时缩进/括号出错 | ⚠️ 实际发生过：首次生成后多了一个 `}` | 已用括号计数校验（138/138、538/538）；`kotlin-lint` 通过 |
| `DebugFlags` 默认关导致行为变化 | ✅ 预期（这是目标） | 该函数原先对所有 guest 跑 2 条 breadcrumb，现在完全不跑 → golden 会少几条 `v53 probe` 行 |
| **golden 契约失配** | ⚠️ 需要考虑 | 若 `BreadcrumbGoldenContractTest` 断言了 `v53 probe` 行，需同步更新（见"验证"） |
| 反射依赖（`ActivityThread` 私有字段） | 低 | 代码未改，只是换了位置 |
| private → object 内的可见性 | 低 | 原 `private fun` 是 VAM 私有；现在 `object` 内 `fun`（默认 public），仅同模块可见（`internal` 更严但 `object` 默认即可） |

## 回退

```powershell
git -C _ref/ShitJumpingVM revert <本批 sha>
```

## 验证

| 层 | 判据 |
| --- | --- |
| 静态 | `kotlin-lint` ✓（51 文件）、`check-imports` ✓（201 文件 441 类型）、`check-jni-contract` ✓（28/33） |
| 编译 | `module-test` 的 `:core:virtualization` job 绿 |
| **golden** | 若 `BreadcrumbGoldenContractTest` 断言 `v53 probe` 行 → **需要同步更新 golden**（行为确实变了：默认不跑） |
| 真机（默认关） | 探针 107 项与上一版一致；`breadcrumb-<pid>.log` **不再有** `v53 probe` 行 |
| 真机（开开关） | `setprop debug.nextvm.secNeoProbe 1` + 启动该 guest → breadcrumb 出现 v53/v55/v56 全套（若该 guest 仍装着） |

## 不在本批

- **A+B 兼容层分离**（Profile 表 + Kotlin 下发位掩码）—— 用户"允许但不紧急"
- **C++ 28 处特判**的判定函数提取 —— 依赖 A+B
- `GuestCompatProfiles`（白名单）尚未建：现在 `run` 内部的包名判断仍是**硬编码**
  （`if (packageName != "com.greenpoint.android.mc10086.activity") return`），
  A+B 落地时才改为查 profile
