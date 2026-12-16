# GlobalPermissionConfigStore.kt

## 职责

- 负责：全局权限配置文件 `<container files>/permissions-global.json` 的读写（`defaultMode` / `grant` / `deny` / `unknownPermission`）；mtime 缓存。
- 不负责：判定（`PermissionViewPolicy`）、guest 级配置（`GuestPermissionConfigStore`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `load(context): PermissionPolicyConfig` | 读配置；缺文件/坏 JSON → 默认（`auto-grant` + 空列表 + `unknownPermission=deny`） | 只读；mtime 缓存 |
| `write(context, cfg): Boolean` | 写 JSON（schema=1），清缓存 | 写文件 |
| `clearCache()` | 清 mtime 缓存 | — |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 缺文件返回默认（不自动创建文件） | 保持最小副作用；写由 `PERMISSION_SET`/手工触发 | 中性 | `load` 结果 |

## 约束与坑

- 路径必须与包可见性（`packages-global.json`）同级：`context.filesDir`。
- `cache` 以 `absolutePath + mtime` 为键（与 `GlobalPackageConfigStore` 同思路，未做 1s TTL）。
