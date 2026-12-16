# UsedPermissionTracker.kt

## 职责

- 负责：记录「guest 实际用到的权限」（`auto-grant` 最小权限集的依据）——运行时 `record()` + `<instance>/permissions-used.json` 基线预载/落盘。
- 不负责：系统权限定义判断、配置读取、判定。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `record(packageName, permission)` | 记一条 used | 内存（ConcurrentHashMap） |
| `used(packageName): Set<String>` | 查询 used 集 | 纯读 |
| `load(instanceDir?, packageName)` | 从 `permissions-used.json` 预载 | 读文件 |
| `save(instanceDir, packageName): Boolean` | 落盘 | 写文件 |
| `clear()` | 清空 | — |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 用「用到集」取代「manifest 声明集」 | 用户 2026-12-16：最小权限集 = 用到的，不是声明的 | 设计选择 | `PermissionDecision.source` |

## 约束与坑

- 骨架阶段：尚未有代理调用 `record()`（下一步接线时在 `checkPermission*` 入口记录）。
- 线程安全：`ConcurrentHashMap.newKeySet()`；文件读写需 try/catch。
