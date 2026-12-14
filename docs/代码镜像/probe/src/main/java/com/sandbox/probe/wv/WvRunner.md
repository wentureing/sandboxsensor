# WvRunner（探针 WebView 实验的栈式执行器，支持栈嵌套栈）

## 职责

按**栈顺序**推进 `WvStep`；**一个 `WvRunner` 本身就是 `WvStep`** —— 所以可以把「一组实验」
（子栈）当成一个步骤塞进上层栈（`addGroup`）。带 label 与开关。

只负责调度：不碰 View、不做 I/O、不决定路径。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvRunner()` / `WvRunner(String name)` | 构造；`name` 用于日志（`BEGIN <name>.<label>`） |
| `WvRunner(Context, Sink)` | 兼容旧签名（等价于 `WvRunner()` + `sink`） |
| `sink(Sink)` | 设输出口（打 `BEGIN/END/SKIP` 行） |
| `add(WvStep)` / `add(String label, WvStep)` | 追加步骤（统一用 `WvStep`） |
| **`addGroup(WvRunner group)`** | **栈嵌套栈**：把组当一个步骤（组名成为它的 label） |
| `enable(String label, boolean)` | 开关：label 匹配的启用/禁用（null/空 = 全部） |
| **`enableOnly(String csv)`** | 只启用 csv 里列出的 label（其余禁用） |
| `onDone(Runnable)` | 全部完成后的回调（可为 null） |
| `size()` | 条目数 |
| `start(WebView)` | 从第 0 步开始推进（主线程） |
| `run(WebView, Runnable next)` | **实现 `WvStep`**：跑完自己的步骤后调 `next` |

## 偏差登记

无。

## 约束与坑

- 每个 `WvStep` 必须调一次 `next`，否则队列停在当前步骤（`onDone` 永不触发）。
- `advance()` 用 `index++` 后调 `step.run(wv, next)`；`next` → `advance` → 天然防重入。
- **`enableOnly` 会遍历当前层的条目并设置 `enabled`**：对组调用时按**组内 label** 过滤
  （Activity 里 `--es only E2,E8` 传给了 `eGroup.enableOnly(...)`）。
- `SKIP <label>` 行会出现在输出里（便于看哪些被跳过）。
- 旧的 `experiments()` / `WvRunner.runAll()` 骨架已移除（2026-12-14）。
