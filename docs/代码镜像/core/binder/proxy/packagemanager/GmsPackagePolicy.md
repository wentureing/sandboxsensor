# GmsPackagePolicy.kt

## 职责

- 负责：GMS 包（`com.google.android.gms` / `gsf` / `vending`）的 `PackageInfo` / `ApplicationInfo` **特例回复策略** —— 先真实 PM，缺失时用 `GmsServiceRouter` 合成；合成期间的重入守卫（同一线程不再合成）。
- 不负责：哪些包算 GMS（`GmsServiceRouter.isGmsPackage`）；guest 可见性白名单（`PackageVisibilityPolicy`）；调用结果记录（`PmTracer`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `attach(router: GmsServiceRouter)` | 接入 GMS 路由器 | 由 `PackageManagerProxy.setGmsRouter` 委派；Log `GMS router connected to PackageManagerProxy` |
| `isGmsPackage(packageName: String?): Boolean` | 是否 GMS 包（null → false） | — |
| `packageInfoForGuest(packageName, callOriginal): PackageInfo?` | guest 进程 `getPackageInfo`：先真实 PM，再合成；无 router / 重入 → null | `callOriginal` 内**不得**再进代理；合成期间 re-entrancy guard 置位 |
| `packageInfoForHost(packageName, callOriginal): PackageInfo?` | 非 guest 分支：非 GMS / 无 router / 重入 → null（调用方回落 `invokeOriginal`）；否则先真实再合成 | 同上 |
| `applicationInfo(packageName: String?): ApplicationInfo?` | `getApplicationInfo` 的 GMS 分支：合成 `PackageInfo` 带 `applicationInfo` 时返回 | 不做重入守卫（与原实现一致） |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 无行为变化（S4b 等价搬迁，对照 `_ref` 旧 `handleGetPackageInfo` / `handleGetApplicationInfo` / `getGmsPackageInfo`） | 规则 10：搬运不改语义 | 等价 | `GmsPackagePolicyTest`（9 条）；`PmTrace` 输出格式不变 |

## 约束与坑

- 日志 TAG 仍为 `"PMProxy"`、文案与原实现逐字一致（`Returning synthesized GMS PackageInfo ... (v=...)`）。
- 守卫是 `ThreadLocal`：跨线程合成可能并发发生，与原实现相同。
- guest 分支的 `isGmsPackage` 检查仍在调用方（`PackageManagerProxy.handleGetPackageInfo`）先做，`packageInfoForGuest` 自身不检查包名（与原 `getGmsPackageInfo` 一致）。
- 纯 JVM 可测（`GmsPackagePolicyTest` 用 fake `GmsServiceRouter`；`PackageInfo()`/`ApplicationInfo()` 仅构造 + 字段赋值，不调 Android 方法）。
