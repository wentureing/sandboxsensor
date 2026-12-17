# PackageGidsPolicy.kt

## 职责

- 负责（骨架，未接线）：由 guest 的 `requestedPermissions` 推出 `getPackageGids` 应返回的 gids（Gaia 实测 `[3002,3003,3001]`）。
- 不负责：权限授予判定（`GuestPermissionDecision`）、`getPackageUid`。

## 函数

| 签名 | 作用 | 状态 |
| --- | --- | --- |
| `gidsFor(requestedPermissions: Array<String>?): IntArray?` | 推 gids | **骨架**：返回 null |

## 偏差登记

| 偏差 | 原因 | 类型 |
| --- | --- | --- |
| 骨架未接线（2026-12-17） | D4，先定接口 | 待办 |

## 约束与坑

- 真机 gid 语义来自权限组：`INTERNET`→3003、`ACCESS_NETWORK_STATE`→3002、`ACCESS_WIFI_STATE`→3001 等；只对「真机也会给的」常驻 gid 做映射（别乱造）。
- 接线点：`PackageManagerProxy` 的 `getPackageGids`（当前未代理 → 透传系统 → 虚拟包无记录 → 空数组）。
