# GuestPermissionDecision.kt

## 职责

- 负责：**权限视图的唯一接线入口**——读全局/guest 配置 + used 集 + overrides → 调 `PermissionViewPolicy.decide`；`systemDefined` 用 `PackageManager.getPermissionInfo` 判断。
- 不负责：代理拦截（`ActivityManagerProxy`/`PackageManagerProxy` 下一步改为调用它）、文件格式。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `decide(packageName, permission, instanceId, declaredPermissions, overrides, hostGranted): PermissionDecision` | overrides 优先 → 配置 + declared + used → `PermissionViewPolicy` | 读文件 + 反射查权限信息 |
| `noteUsed(packageName, permission)` | 记录 used | 内存 |
| `instanceDir(instanceId): File?` | `<files>/virtual/data/<instance>` | 纯计算 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 已接线：`ActivityManagerProxy.handleCheckPermissionForGuest`、`PackageManagerProxy.handleCheckPermission`/`handleCheckUidPermission`（2026-12-16） | 统一三处重复的权限决策；`noteUsed` 在 `decide` 之前（用到的权限即计入 used） | 行为变更（新配置生效；`perm.asus` 等未定义权限转 denied） | `source` 字段 + `Timber` `checkPermission … -> 0/-1 (source)` |

## 约束与坑

- `isSystemDefined` 调 `context.packageManager.getPermissionInfo`（容器 PM 代理放行 → 真实 PM）；异常视为未定义。
- `overrides`（`VirtualApp.permissionOverrides`）保留最高优先级（兼容既有 `permissionOverrides`）。
