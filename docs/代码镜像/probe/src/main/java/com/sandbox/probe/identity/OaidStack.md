# OaidStack.java

## 职责

- 负责：OAID 子栈（`OAID begin` → `env` → `vivo` → `bind` → `provider` → `OAID end`）。
- 不负责：各步骤内部逻辑、开关（子栈内部不做 enableOnly）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `step(Activity, Sink): WvStep` | 返回一个可推进步骤：跑完子栈后调 `next` | 依赖主线程 Looper（bind 步骤 `postDelayed`） |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 原 `OaidProbe.run` 的同步顺序执行 → 4 个子步骤栈 | 栈式执行 + 按职责拆文件（用户 2026-12-15 允许） | 行为变更（调度方式，输出内容一致） | `OAID ` 行与宿主/容器实测一致 |
| `OAID end` 由 `onDone` 输出 | 子步骤异步完成（bind 组等待 1.5s）后再收尾 | 必要偏差 | 同上 |

## 约束与坑

- 不设 sink（避免引入 BEGIN/END 行）。
- 顺序必须保持 `env → vivo → bind → provider`，与旧输出顺序一致。
