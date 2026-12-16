# PermissionViewPolicy.kt

## 职责

- 负责：guest 权限视图判定（纯逻辑、单一来源）——`PermissionMode`（`auto-grant` 最小权限集 / `host` / `inherit`）、`PermissionPolicyConfig`（全局）、`GuestPermissionConfig`（guest）、`PermissionDecision(granted, source)`。
- 不负责：读文件（store 在 `core:binder/proxy/identity`）、记录「用到」（`UsedPermissionTracker`）、`systemDefined`/`hostGranted` 的获取（调用方传）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `decide(permission, declaredByGuest, usedByGuest, hostGranted, systemDefined, global, guest): PermissionDecision` | 按优先级判定：`guest.deny > guest.grant > global.deny > global.grant > unknown(systemDefined=false) > mode(auto-grant: declared && used 即授；host: declared && used && hostGranted)` | 纯函数 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| `auto-grant` = **声明过 ∩ 用到**（declared && used），不是按 manifest 声明全授 | 用户 2026-12-16：「最小权限集 = 用到的，不是声明的」；未声明的权限真机永远 denied → 声明是必要条件，used 做最小化 | 设计选择 | source=`auto-grant` / `not-declared` / `not-used` |
| `unknownPermission` 默认 `deny` | 系统未定义/自定义权限（`com.asus.msa.*`）真机是 -1 | 对齐真机 | source=`unknown-permission` |

## 约束与坑

- source 字段用于观测与排障（`auto-grant`/`not-declared`/`not-used`/`host`/`host-denied`/`guest-grant`/`guest-deny`/`global-grant`/`global-deny`/`override`/`unknown-permission`/`unknown-mode`）。
- 显式 `grant` 列表优先于「未声明/未用到」——用于配置白名单；`deny` 优先于一切。
