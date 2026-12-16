# PackageVisibilityPolicy.kt

## 职责

- 负责：包可见性 / 跨容器调用允许的判定（四层模型，2026-12-15）：宿主全局包名 + 容器内部包名 + guest 配置 + 全局白名单。
- 不负责：配置读写（`PackageConfigStore` / `GlobalPackageConfigStore`）、启动决策（`CrossPackageLaunchPolicy`）、宿主真实 PM 反射（`HostPackageQuery`）。

## 规则（guest 视角）

| 判定 | 规则 |
| --- | --- |
| `isContainerPackageName(pkg)` | `pkg == VirtualConstants.HOST_PACKAGE`（`com.nextvm.app`）或含 `nextvm`（忽略大小写）→ true（**纯函数**） |
| `isHostPackageVisible(context, instanceId, pkg, hostSystem)` | **容器包（`isContainerPackageName`）→ 隐藏（最先判）**；系统包/宿主自身包 → 可见；guest `hiddenHostPackages` → 隐藏；guest `visibleHostPackages` → 可见；`GlobalPackageConfigStore.hostPackages`（宿主全局包名）→ 可见；`globalWhitelist` → 可见；否则隐藏 |
| `isVirtualPackageVisible(context, instanceId, pkg)` | 默认全部可见；guest `hiddenVirtualPackages` 列出则隐藏 |
| `isHostCallAllowed(context, instanceId, pkg)` | guest `hiddenHostPackages` → 否；guest `visibleHostPackages` → 是；`globalWhitelist` → 是（但不得超过 guest 的隐藏） |
| `isHostUserInstalledPackage(pkg)` | 宿主上是否用户安装包（`FLAG_SYSTEM == 0`，走 `HostPackageQuery`） |
| `shouldExposeHostPackage(...)` | 兼容旧名 = `isHostPackageVisible` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新增四层规则（2026-12-15，用户口径） | 宿主列表真实 + 内部包默认可见 + guest 可调 + 全局白名单 | 必要偏差（设计变更） | 真机 W45 / 配置内容 |
| 新增「容器包一律隐藏」（2026-12-16，用户口径）：`isContainerPackageName` 命中 → false，**优先于** `hostSystemPackage` | deepseek 启动 trace 见 `getPackageInfo(com.nextvm.app)` 与 `telephony.getNetworkTypeForSubscriber(…, com.nextvm.app)` → 容器包名被应用看到；要求包可见性排除任何带容器字样的包 | 对齐（用户口径） | `PackageVisibilityPolicyTest`；容器探针/`debug-trace.log` 不再出现 `PackageInfo(com.nextvm.app)` |
| 例外（仅在 `PackageManagerProxy`，不在 Policy）：**WebView（Chromium）调用方**查容器包名 → 映射为 guest 自己的 PackageInfo/ApplicationInfo（非 null，不是容器信息） | Chromium `BuildInfo.getAll` 查宿主包名，null → `ExceptionInInitializerError`（WebView 崩）；用户要求限制谁知道容器包存在 → 只有 WebView 调用方放行（`WebViewCallerDetector`） | 必要偏差（对齐真机 WebView 可用） | `WebViewCallerDetectorTest`；`Mapping container PackageInfo … (webview caller)` 日志 |

## 约束与坑

- `hostSystemPackage` 由调用方传入（`ApplicationInfo.flags & FLAG_SYSTEM`）。
- 依赖 `Context` / `ApplicationInfo`，纯 JVM 不可测。
