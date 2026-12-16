# GuestPermissionDecision.kt

## 职责

- 负责：**权限视图的唯一接线入口**——读全局/guest 配置 + used 集 + overrides → 调 `PermissionViewPolicy.decide`；`systemDefined` 用 `PackageManager.getPermissionInfo` 判断。
- 不负责：代理拦截（`ActivityManagerProxy`/`PackageManagerProxy` 下一步改为调用它）、文件格式。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `decide(packageName, permission, instanceId, overrides, hostGranted): PermissionDecision` | overrides 优先 → 配置 + used → `PermissionViewPolicy` | 读文件 + 反射查权限信息 |
| `noteUsed(packageName, permission)` | 记录 used | 内存 |
| `instanceDir(instanceId): File?` | `<files>/virtual/data/<instance>` | 纯计算 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新类（骨架） | 统一 `ActivityManagerProxy`/`PackageManagerProxy`/wifi 三处重复的权限决策 | 设计选择 | 接线后查 `source` |

## 约束与坑

- `isSystemDefined` 调 `context.packageManager.getPermissionInfo`（容器 PM 代理放行 → 真实 PM）；异常视为未定义。
- `overrides`（`VirtualApp.permissionOverrides`）保留最高优先级（兼容既有 `permissionOverrides`）。
