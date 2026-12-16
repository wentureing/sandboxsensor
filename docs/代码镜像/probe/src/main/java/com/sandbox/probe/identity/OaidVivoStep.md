# OaidVivoStep.java

## 职责

- 负责：vivo OAID 正确入口 —— `resolveContentProvider`、`query OAID/VAID/AAID/UDID`、`VMS_ID_SERVICE`/旧口径 `resolveService`。
- 不负责：其它厂商（bind 组 / provider 组）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `run(wv, next)` | 输出 `OAID vivo-*` 行后调 `next` | 只读；异常记 `EX=` |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| vivo 用 `ContentResolver.query` 而非 `bindService` | 联网核对（Android_CN_OAID `VivoImpl`）；旧探针裸 Intent bind 必然失败 | 行为修正（正确调用方式） | 宿主/容器 `OAID vivo-OAID value=len64:…` |
| 保留 `vivo-legacy resolveService` 一行 | 与旧记录对照（不 bind） | 中性 | 同上 |

## 约束与坑

- URI 为 `content://com.vivo.vms.IdProvider/IdentifierId/{OAID|VAID|AAID|UDID}`，读 `value` 列。
- 本机实测 VAID/UDID 返回 `cursor=null`（provider 只实现部分 key）。
- 全 0 值由 `OaidUtil.mask` 标注 `(allzero)`（用户关闭广告标识符时）。
