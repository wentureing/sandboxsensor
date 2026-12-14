# WvGaiaShapeExperiment（E4：Gaia 形态路径）

## 职责

复现 Gaia 的路径形状，验证「**路径中含 `data/user/0/<guest>/files` 形态**」是否就是 Gaia 能
`text/html` 的原因。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvGaiaShapeExperiment(Context, WvRunner.Sink)` | 构造 |
| `run(WebView)` | 写两条路径 → 依次 `loadUrl` → 输出 `E4.gaia ct=…` / `E4.b ct=…` |

两条路径：

| tag | 路径 |
| --- | --- |
| `E4.gaia` | `/data/user/0/com.nextvm.app/gaia/data/user/0/<guest>/files/e4_gaia.html`（**模仿 Gaia**） |
| `E4.b` | `/data/user/0/com.nextvm.app/data/user/0/<guest>/files/e4_b.html`（简化） |

## 偏差登记

- **依据**：Gaia 实测（W35a，2026-11）路径
  `/data/user/0/com.app.hider.master.pro.cn/gaia/data/user/0/com.sandbox.probe/files/x.html` → `text/html`；
  我们同类路径（`/data/user/0/com.nextvm.app/files/virtual/data/<inst>/files/x.html`）→ `text/plain`。
  **两者都在 `/data/user/0/<host>/` 下**，差别只在中间形状。
- `ctx.getPackageName()` 在容器内返回 guest 包名（= `com.sandbox.probe`），与 Gaia 的 `<guest>` 段对应。

## 约束与坑

- 需要 `/data/user/0/com.nextvm.app/gaia/...` 可写（guest 进程 uid = 容器 uid，可写）。
- `run()` 会替换 `WebViewClient`（经 `loadAndReadMime`）。
- 在 Activity 里用 `postDelayed(..., 45000)` 排在 E3 之后（E2 7 条 ≈ 10s、E3 2 条 ≈ 3s）。
