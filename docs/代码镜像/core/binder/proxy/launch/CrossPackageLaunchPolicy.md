# CrossPackageLaunchPolicy.kt

## 职责

- 负责：跨包启动门的纯逻辑决策（给定目标包、宿主包、是否宿主用户安装包、是否白名单 → PASS / DENY_NOT_FOUND）。
- 不负责：binder parcel 解析、ActivityNotFoundException 抛出（调用方 `ActivityBinderWrap` 的 not-rewritten 分支）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `decide(targetPackage, hostPackageName, isHostUserInstalled, whitelisted): CrossPackageLaunchAction` | 规则：未指名/宿主自身/非宿主用户安装包 → PASS；宿主用户安装包 + 白名单 → PASS；否则 `DENY_NOT_FOUND` | 无副作用；纯函数 |

`enum CrossPackageLaunchAction { PASS, DENY_NOT_FOUND }`

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新增（原实现无此门） | 修「guest 显式启动宿主其它应用时回落到宿主真实应用（探针跨包）/ 隐藏包仍被拉起」 | 必要偏差（设计文档 §2.2） | `BinderWrap` 日志 `start denied: hidden host package ...` |

## 约束与坑

- 只对**显式** intent 生效（`intent.component != null`）；隐式 intent 仍走系统解析。
- 只拦「宿主用户安装包」；系统包与宿主自身包永远 PASS。
- 判据由调用方计算后传入（`isHostUserInstalled` 来自 `HostPackageQuery`，`whitelisted` 来自该 guest 的 `PackageConfigStore`）。
- 纯 JVM 可测：`CrossPackageLaunchPolicyTest` 覆盖规则表 5 条。
