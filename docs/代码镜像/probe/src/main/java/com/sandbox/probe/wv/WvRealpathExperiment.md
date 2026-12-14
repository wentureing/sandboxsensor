# WvRealpathExperiment（E1：realpath 判定）

## 职责

验证「WebView `file://` 的 MIME 取决于 **realpath 是否成功**」这一源码结论。
做法：对**同一文件**取两条路径（真实沙箱路径 / 合成路径），分别记录
`exists` / `len` / **`getCanonicalPath()`**（Java 侧同样是 realpath）。

不负责：启 WebView、改容器、写文件。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvRealpathExperiment(Context, Sink)` | 构造 |
| `run(File realFile)` | 跑 E1；返回 `WvExperiment`（id=`E1`），内容同时经 `Sink` 输出 |

## 偏差登记

**依据**：`content/browser/loader/file_url_loader_factory.cc`

```cpp
// L539-540
base::FilePath full_path = base::MakeAbsoluteFilePath(path);   // = realpath
// L701
if (!net::GetMimeTypeFromFile(full_path, &head->mime_type)) {   // 用 full_path，不是 path
  net::SniffMimeType(..., request.url, ...,
      ForceSniffFileUrlsForHtml() ? kEnabled : kDisabled);      // 默认 Disabled
}
```

- `MimeUtil::GetMimeTypeFromFile`（`net/base/mime_util.cc:316`）**纯按扩展名**，`.html` 必中。
- 故「guest 看到但真实 FS 不存在的路径」→ realpath 失败 → MIME 判定失败 → sniffing 被 `file://`+`kDisabled` 挡住 → `text/plain`。
- 偏差：探针用 Java 的 `getCanonicalPath()` 代表 Chromium 的 `MakeAbsoluteFilePath`。
  **两者语义一致（都是 realpath），但实现不同**：Chromium 走 native，Java 走 libcore →
  **若我们的 hook 只覆盖了其中一条，两者结果会不一致**，这本身也是要观测的信号。

## 约束与坑

- 必须在**有文件**时跑（`realFile != null`），否则 `E1 skip`。
- 只读观测：不创建、不删除、不写文件。
- `getCanonicalPath()` 失败（文件不存在）时抛 `IOException` —— 代码把它格式化成 `EX:IOException:...` 输出，不抛出。
- 结论判读：`E1.synth` 的 `canonical` 若为 `EX:...` 或与 `E1.real` 不同 → **realpath 假设成立**。
