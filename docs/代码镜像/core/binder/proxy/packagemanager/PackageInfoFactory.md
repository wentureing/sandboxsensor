# PackageInfoFactory.kt

## 职责

- 负责：虚拟包（guest 内已安装应用）的 `PackageInfo` / `ApplicationInfo` / `ActivityInfo` 组装与**签名补齐**（旧式 `GET_SIGNATURES` 兜底、APK 直解析 `parseApkDirect` / `extractSignatures` / `buildApplicationInfo` 的保留实现）；以及 activity 主题读取（`activityTheme` / `selectActivityTheme`）。
- 不负责：宿主包可见性（`PackageVisibilityPolicy`）、GMS 特殊回复（`GmsPackagePolicy`）、binder 派发（`PackageManagerProxy`）、虚拟包数据本身（`VirtualPackageManagerService` 是数据源）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `virtualPackageInfo(packageName, flags): PackageInfo?` | `virtualPm.getPackageInfo` + 缺签名时 `fillLegacySignatures` | `fillLegacySignatures` 仅在 `flags` 含 `GET_SIGNATURES` 且 `info.signatures == null` 时调 `context.packageManager.getPackageArchiveInfo`；**返回 null 时兜底 `ApkSigningBlock.certificates(File(apkPath))`（v2/v3 证书 DER → `Signature[]`，2026-12-16）** |
| `virtualApplicationInfo(packageName, flags): ApplicationInfo?` | 透传 `virtualPm.getApplicationInfo` | — |
| `virtualActivityInfo(component, flags): ActivityInfo?` | 透传 `virtualPm.getActivityInfo` | — |
| `activityTheme(packageName, activityName): Int` | 取虚拟包的 activity 主题 | `virtualPm.getPackageInfo(..., GET_ACTIVITIES or GET_META_DATA)`，转 `selectActivityTheme` |
| `selectActivityTheme(pkgInfo, activityName): Int`（companion, internal） | 纯逻辑：`null → 0`；activity 命中且 `theme != 0` → 该 theme；否则 `applicationInfo?.theme ?: 0` | 无副作用 |
| `parseApkDirect(app)`（private，`@Suppress("UnusedPrivateMember")`） | 从 APK 重建 PackageInfo 写 `packageInfoCache`（2026-09-26 起无调用者，保留兜底） | 需要 `ApkManifestExtractor` |
| `extractSignatures(apkPath, packageName, info)`（private） | 先 `GET_SIGNING_CERTIFICATES`，回落 `GET_SIGNATURES` | — |
| `buildApplicationInfo(app)`（private，`@Suppress("UnusedPrivateMember")`） | 组装虚拟 ApplicationInfo（含 GMS meta-data、path fidelity 合成路径） | 保留兜底，无调用者 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 无行为变化（S4c 等价搬迁，对照 `_ref` 旧 `PackageManagerProxy`: `getActivityTheme` / `fillLegacySignatures` / `parseApkDirect` / `extractSignatures` / `buildApplicationInfo` 与三个 virtual 分支） | 规则 10：搬运不改语义 | 等价 | `PackageInfoFactoryTest`（5 条）；`PMProxy` 日志文案逐字不变（`Returning virtual PackageInfo for …`、`fillLegacySignatures: …`） |
| `fillLegacySignatures` 的 v149 长注释压缩为一行 | 规则 8：详细描述在文档 | 中性（注释） | — |
| `activityTheme` 拆出 `selectActivityTheme` 纯函数 | 便于纯 JVM 单测（原实现无法测试） | 中性偏差（等价重构） | `PackageInfoFactoryTest` |
| `fillLegacySignatures` 增加 APK Signing Block（v2/v3）兜底（2026-12-16） | 容器内 `getPackageArchiveInfo(容器私有 apkPath, GET_SIGNATURES)` 返回 null（`sign.sha1=(none)`，日志 `archive/signatures null`）→ 直接解析 APK 的 Signing Block 证书 | 修复（对齐真机 `signatures`） | `ApkSigningBlock.certificates` / 单测 `ApkSigningBlockTest`；探针 `OAID sign.sha1` 非 `(none)` |

## 约束与坑

- 2026-12-17：`fillPermissionFlags` 每个权限位 = `REQUESTED_PERMISSION_REQUIRED | (GRANTED if granted)`（补 REQUIRED 位；探针 `PKGINFO perms flags0` 应为 2/3）。
- 2026-12-17：`fillSigningInfo`（方案 B）—— `GET_SIGNING_CERTIFICATES` 且 `info.signingInfo == null` 时，用 `context.packageManager.getPackageArchiveInfo(apkPath, GET_SIGNING_CERTIFICATES)?.signingInfo` 补（系统归档解析）。**自造 SigningInfo（反射 hidden `SigningDetails`）暂不实现**（non-SDK 限制 + 轮换/多签语义还原不了），失败保留 null 并记录日志。

- 2026-12-16：`virtualPackageInfo` 新增 `fillPermissionFlags`（`GET_PERMISSIONS` 时按 `GuestPermissionDecision.decide` 填 `requestedPermissionsFlags`；**不 noteUsed** → 跟随 used 集）；`fillLegacySignatures` 的 APK 路径优先 `virtualPm.getRecord(pkg)?.virtualApp?.apkPath`（假说 A 修复）。

- **不可纯 JVM 测的部分**：`virtualPackageInfo` / `fillLegacySignatures` / `parseApkDirect` / `buildApplicationInfo` 依赖 `Context.packageManager`、`VirtualPackageManagerService`（Android 对象），因此没有对应单测；只有 `selectActivityTheme` 是纯逻辑被覆盖。
- `context.packageManager.getPackageArchiveInfo` 不会被 `PackageManagerProxy` 拦截（无重入）；改成 `getPackageInfo` 会递归。
- 日志 TAG 仍为 `"PMProxy"`、文案与原实现一致。
- `packageInfoCache` 只在 `parseApkDirect` 写、无读取（历史遗留）。
- `virtualPm` 是数据源；本工厂不做「是不是虚拟包」的判断（调用方已判断）。
