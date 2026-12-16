# OaidEnvStep.java

## 职责

- 负责：OAID 前置条件行 —— `OAID env …`（系统属性）、`OAID perm.*`（权限授权）、`OAID decl=…`（manifest 声明）、`OAID sign.sha1=…`。
- 不负责：各厂商通道调用。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `run(wv, next)` | 输出 env/perms/sign 后调 `next` | 只读；反射 `SystemProperties` 失败记 `EX:` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 原 `OaidProbe` 的 `env/perms/sign` 搬出 | 按职责拆步骤（2026-12-15） | 等价搬迁（行文一致） | `OAID env/perm/decl/sign` 行 |

## 约束与坑

- 权限清单含 `android.permission.ACCESS_WIFI_STATE`、`com.asus.msa.SupplementaryDID.ACCESS`、`com.google.android.gms.permission.AD_ID`、`READ_PHONE_STATE/NUMBERS/READ_BASIC_PHONE_STATE`、`com.oplus.ocs.permission.third`。
- 签名 SHA1 只输出前 8 + 后 8 + len=40（不泄漏完整证书）。
