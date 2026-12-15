# PackageVisibilityPolicy.kt

## 职责

- 负责：判断一个「宿主包」对 guest 是否可见（系统包 / 宿主自身 / 白名单），以及「宿主上是否为用户安装包（非系统）」。
- 不负责：启动决策（`CrossPackageLaunchPolicy`）、配置读写（`PackageConfigStore`）、宿主真实 PM 反射（`HostPackageQuery`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `shouldExposeHostPackage(context, instanceId, packageName, hostSystemPackage): Boolean` | 可见性判定：系统包 → true；宿主自身包 → true；否则查该 guest 白名单 | 读 `PackageConfigStore.load`（有 1s 缓存） |
| `isHostUserInstalledPackage(packageName: String): Boolean` | 宿主上是否用户安装包（`FLAG_SYSTEM == 0`） | 走 `HostPackageQuery.applicationInfo`；查不到返回 false |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新增白名单分支（`visibleHostPackages`） | 允许 guest 看到并拉起宿主已安装应用（如登录组件微信） | 必要偏差（设计文档 §2.1） | `PMProxy` 日志 `Hiding host PackageInfo from Guest` 是否消失 |
| `isHostUserInstalledPackage` 走原始 IPackageManager 反射 | `context.packageManager` 会递归进代理；`AppGlobals` 编译不可见 | 必要偏差 | 跨包启动门拒绝/放行日志 |

## 约束与坑

- `shouldExposeHostPackage` 的 `hostSystemPackage` 由调用方传入（`handleGetPackageInfo` 用真实 `ApplicationInfo.flags` 计算）；此前误传的常量 `false` 已修正。
- 纯 JVM 不可测（依赖 `Context`/`ApplicationInfo`）；跨包决策的规则部分在 `CrossPackageLaunchPolicyTest` 覆盖。
