# WvRunner（探针 WebView 实验的栈式执行器）

## 职责

按**栈/队列顺序**推进 `WvStep`（2026-12-14 重写，取代 `runAll` 里的 20 层嵌套回调）。
只负责调度：不碰 View、不做 I/O、不决定路径。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvRunner()` / `WvRunner(Context, Sink)` | 构造（后一个为兼容旧签名，当前 `runAll` 用无参） |
| `add(WvStep)` | 追加步骤（按加入顺序执行） |
| `onDone(Runnable)` | 全部步骤完成后的回调（可为 null） |
| `size()` | 已登记步骤数 |
| `start(WebView)` | 从第 0 步开始推进（主线程） |

## 偏差登记

无。

## 约束与坑

- 每个 `WvStep` **必须调一次 `next`**，否则队列停在当前步骤（`onDone` 永不触发）。
- `advance()` 用 `index++` 后调 `step.run(wv, next)`；`next` 调用即 `advance` → 天然防重入。
- **旧字段（2026-12-13 版）已移除**：当时 `WvRunner` 里还留着 `experiments()` / `Sink` 字段 / `runAll()` 骨架；
  现在 `Sink` 仍在（各实验类用它输出），但 `WvRunner` 不再持有 `ctx`/`sink` 字段。
- `runAll`（旧骨架）已删除 —— 若有引用会编译失败并提醒。
