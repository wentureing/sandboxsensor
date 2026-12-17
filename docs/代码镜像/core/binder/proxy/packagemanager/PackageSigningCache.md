# PackageSigningCache.kt

## 职责

- 负责（骨架，未接线）：安装/注册时解析一次 `signatures` + `signingInfo` 并缓存，查询时返回缓存 → 对齐真机「签名安装时确定」（见 `docs/输出/记录/记录-20261216-容器缺陷-Gaia对照与方案.md` §十八）。
- 不负责：APK 解析（`fillLegacySignatures` / `fillSigningInfo` 现有路径）、record 存储。

## 函数

| 签名 | 作用 | 状态 |
| --- | --- | --- |
| `data class Entry(signatures: Array<Signature>?, signingInfo: Any?)` | 缓存数据结构（`Any?` 避免 API<28 类加载 `SigningInfo`） | 定义 |
| `get(instanceId: String): Entry?` | 查询缓存 | **骨架**：返回 null |
| `put(instanceId: String, entry: Entry)` | 写入缓存（安装/注册后） | **骨架**：空体 |
| `remove(instanceId: String)` | 卸载清理 | **骨架**：空体 |
| `apply(info: PackageInfo)` | 把缓存写进 PackageInfo | **骨架**：空体 |

## 偏差登记

| 偏差 | 原因 | 类型 |
| --- | --- | --- |
| 骨架未接线（2026-12-17） | 先定接口；用户要求「签名语义区别记录 + 后续实现缓存」 | 待办（下一步实现） |

## 约束与坑

- 接线点：`PackageInfoFactory.virtualPackageInfo`（先 `apply`，未命中再走 `fillLegacySignatures` / `fillSigningInfo`）、`VirtualPackageManagerService.registerPackage`/`unregisterPackage`（`put`/`remove`）。
- 缓存后签名在同一 instance 内稳定；APK 文件被改不影响 API 返回（与真机一致）。
