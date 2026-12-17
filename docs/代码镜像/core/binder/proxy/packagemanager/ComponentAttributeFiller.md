# ComponentAttributeFiller.kt

## 职责

- 负责（骨架，未接线）：用系统归档解析（`GET_ACTIVITIES`）或 `ApkManifestExtractor` 给虚拟 `ActivityInfo` 补 `exported` / `theme`（探针：容器 `false / 0x0`，Gaia `true / 0x103022e`）。
- 不负责：签名、组件注册、intent 解析。

## 函数

| 签名 | 作用 | 状态 |
| --- | --- | --- |
| `fillActivityAttributes(apkPath: String, activities: Array<ActivityInfo>?): Boolean` | 补 exported / theme，成功返回 true | **骨架**：返回 false |

## 偏差登记

| 偏差 | 原因 | 类型 |
| --- | --- | --- |
| 骨架未接线（2026-12-17） | D5 剩余项，先定接口 | 待办 |

## 约束与坑

- 实现时优先 `getPackageArchiveInfo(apkPath, GET_ACTIVITIES)`（系统解析，含 exported/theme）；archive null 再退 `ApkManifestExtractor`（需扩字段）。
- `activities` 11 vs Gaia 12 的计数差也在这一带排查（是解析漏项还是 alias 计数口径）。
