# OaidProviderStep.java

## 职责

- 负责：provider/反射类 OAID 通道（meizu query / nubia call / xiaomi 反射 / gms 包存在）。
- 不负责：bind 类通道与 vivo。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `run(wv, next)` | 依次输出 4 类结果后调 `next` | 只读；异常记 `EX=`；nubia client 必须 close |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 魅族改为真正 `query(selectionArgs={"oaid"})`；努比亚改为 `client.call("getOAID")`；补小米反射 | 联网核对各厂商正确入口 | 行为修正 | 宿主/容器两端均为 null/CNFE |

## 约束与坑

- 努比亚 bundle：`code==0` 取 `id`，非 0 取 `message`。
- 小米 `IdProviderImpl` 在非 MIUI 上 ClassNotFound → 记 `EX=` 属预期。
