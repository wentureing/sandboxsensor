# WvDataAreaExperiment（E2：data 区假设）

## 职责

验证假设：**WebView `file://` 的 MIME 判据是「URL 路径是否落在 `/data/user/0/<host>/...` 下」**，
而不是"文件实际在哪"。

做法：同一份 HTML 写到 7 条路径 → 逐条 `loadUrl` → 用 `WvMimeExperiments.loadAndReadMime`
读 `document.contentType` → 输出 `E2 <path> write=…` / `E2 <path> ct=…`。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvDataAreaExperiment(Context, WvRunner.Sink)` | 构造；路径表在构造时固定（7 条） |
| `run(WebView)` | 逐条写文件 + 加载 + 记录（异步串行，走 `onReceiveValue` 回调） |

> **Sink 统一用 `WvRunner.Sink`**（2026-12-14 修正：此前 `WvDataAreaExperiment` 自己定义了一个同名
> `Sink` 接口，导致 `WebViewProbeActivity:418` 传 `WvRunner.Sink` 时编译失败 —— 已删除重复定义）。

路径表（7 条）：

| # | 路径 | 用途 |
| --- | --- | --- |
| 1 | `/data/user/0/<host>/files/e2_files.html` | 已知形态（≈W18）→ 期望 `text/plain` |
| 2 | `/data/user/0/<host>/vsdata/e2_nonstd.html` | **非标准子目录**（验证"第二段"是否关键） |
| 3 | `/data/user/0/<host>/cache/e2_cache.html` | 标准 cache 子目录 |
| 4 | `/data/user/0/<host>/e2_root.html` | data 区根 |
| 5 | `/data/data/<host>/files/e2_data.html` | symlink 等价写法 |
| 6 | `/storage/emulated/0/vsandbox/e2_vsbox.html` | 对照（期望 `text/html`） |
| 7 | `/data/local/tmp/e2_tmp.html` | 对照（期望 `text/html`） |

## 偏差登记

- 路径里 `host` 硬编码为 `"com.nextvm.app"`（探针无 `VirtualConstants` 依赖）。
  **若将来 HOST_PACKAGE 改了，这里要同步**。
- 写文件走 `FileOutputStream` → 会被容器 hook 翻译（如果命中规则）；本实验**观察的就是**翻译后的表现。

## 约束与坑

- `run()` 会**替换** WebView 的 `WebViewClient`（经 `loadAndReadMime`）—— 必须在 W 系列全部结束后调用（已接在 `runW30` 回调之后）。
- 7 条路径异步串行，全部跑完才打 `E2 done`。
- 部分路径可能写失败（如 `/data/user/0/<host>/vsdata` 无权限）→ 输出 `write=FAIL …`，跳过判定。
- `/data/user/0/<host>/` 的写权限来自 guest 进程 uid（与容器同 uid），不是 root。
