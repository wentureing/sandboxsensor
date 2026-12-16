# OaidBindStep.java

## 职责

- 负责：OAID bind 类厂商通道（msa / huawei ×3 / heytap / oplus-ext / samsung / zui / asus）的 resolve + bind + connected 探测；统一等待 1.5s 后 unbind 并推进 `next`。
- 不负责：provider/反射类通道（`OaidProviderStep`）、vivo（`OaidVivoStep`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `run(wv, next)` | 依次发起各通道 bind，`postDelayed(1500)` 后输出 unbind=done 并调 `next` | **主线程**；每个 bind 立即记录 resolve/bind 行；connected 由回调异步记录 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| MSA action 改为 `com.bun.msa.action.bindto.service` + 先 `startForegroundService(MsaKlService)` + extra pkgname | 联网核对（`MsaImpl`）；旧探针 action 写错 | 行为修正 | 非 MSA 机 `skip=pkg-missing` |
| unbind 由每通道 `postDelayed` 改为组内统一等待 | 栈式执行需要「组完成才能 next」 | 必要偏差（输出行仍在） | `OAID <tag> unbind=done` |

## 约束与坑

- 等待 1.5s 是**硬延迟**：保证 onServiceConnected 有机会回调；不能省略（否则栈立刻推进）。
- `startForegroundService` 只在 `com.mdid.msa` 存在时调用（本机不存在 → skip）。
- bind 只 bind/unbind，不调用 AIDL 方法（无第三方依赖）。
