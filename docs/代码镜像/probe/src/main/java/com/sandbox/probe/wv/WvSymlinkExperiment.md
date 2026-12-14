# WvSymlinkExperiment（E3：symlink 判定）

## 职责

区分判据是 **URL 字符串** 还是 **实际路径**：

- target：`/data/user/0/com.nextvm.app/files/e3_target.html`（真实存在）
- symlink：`/data/local/tmp/e3_link.html` → target（该 URL **不含** `/data/user/0/`）
- 先 `loadUrl(target)`，再 `loadUrl(link)`，记录 `document.contentType`

| 结果 | 含义 |
| --- | --- |
| link = `text/html` | 判据是 **URL 字符串** |
| link = `text/plain` | 判据是 **实际路径**（realpath 后仍指向 `/data/user/0/`） |

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvSymlinkExperiment(Context, WvRunner.Sink)` | 构造 |
| `run(WebView)` | 写 target → 尝试 `Os.symlink` → 依次 load target / link → 输出 `E3 …` |

## 偏差登记

- 用 `android.system.Os.symlink`（API 21+）创建符号链接。
- `/data/local/tmp` 对 app 进程可能没有写权限 → 失败时输出
  `E3 symlink FAIL … —— 需 adb: ln -s <target> /data/local/tmp/e3_link.html`，由外部补建后再跑（探针仍会 load link，若不存在则是 `about:blank`）。

## 约束与坑

- 会替换 WebView 的 `WebViewClient`（经 `WvMimeExperiments.loadAndReadMime`）。
- **必须等 E2 跑完再调用**（在 Activity 里用 `wv.postDelayed(..., 25000)` 排在 E2 之后）。
- 若 symlink 建立失败且没有 adb 补建，`E3.link` 的结果不可用（看 `E3 symlink FAIL` 那行判断）。
