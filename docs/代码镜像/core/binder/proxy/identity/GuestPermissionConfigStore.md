# GuestPermissionConfigStore.kt

## 职责

- 负责：guest 权限配置文件 `<instance>/permissions.json` 的读写（`mode: inherit|auto-grant|host`、`grant`、`deny`）。
- 不负责：全局配置、判定。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `load(instanceDir: File?): GuestPermissionConfig` | 读；缺/坏 → 默认（`inherit` + 空） | 纯读 |
| `write(instanceDir, cfg): Boolean` | 写 JSON（schema=1） | 写文件 |
| `fileOf(instanceDir): File` | 文件路径 `permissions.json` | — |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 独立 `permissions.json`（不并入 `package-config.json`） | 用户确认：用 `permissions.json`；避免污染包可见性 schema | 设计选择 | 文件存在 |

## 约束与坑

- 调用方负责把 `instanceId` 映射成 `instanceDir`（`GuestPermissionDecision.instanceDir`）。
