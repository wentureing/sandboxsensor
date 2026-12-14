# 调研：A1 决定性源码 —— WebView `file://` 的 MIME 取决于「realpath 是否成功」（2026-12-13）

> 用户要求：继续调查源码，允许先获取目录；相关项目有没有 GitHub 仓库先获取目录。
> 方法：改用 **GitHub 镜像**（`chromium/chromium`，tag `126.0.6478.71`）列目录（避开 googlesource 限流）。
> **本文是 A 系列的收网结论：找到了能解释全部数据（含 Gaia）的机制。**

---

## 一、目录导航过程（先列目录，不盲试）

| 目录 | 结果 |
| --- | --- |
| `net/url_request/`（55 条） | ❌ **没有** file loader（`file_url_loader.cc` 不存在，此前的 404 不是网络问题） |
| `services/network/`（247 条） | ❌ 只有 `url_loader.cc`，无 file 专用 loader |
| **`content/browser/loader/`（75 条）** | ✅ **`file_url_loader_factory.cc`** ← 就是它 |

---

## 二、决定性源码（`content/browser/loader/file_url_loader_factory.cc`）

```cpp
// L539-546
// Full file path with all symbolic links resolved.
base::FilePath full_path = base::MakeAbsoluteFilePath(path);     // ← 相当于 realpath()
if (file_access_policy == FileAccessPolicy::kRestricted &&
    !GetContentClient()->browser()->IsFileAccessAllowed(path, full_path, profile_path)) {
  OnClientComplete(net::ERR_ACCESS_DENIED, std::move(observer));
  return;
}

// L701-710
if (!net::GetMimeTypeFromFile(full_path, &head->mime_type)) {     // ← 用 full_path（不是 path）
  std::string new_type;
  net::SniffMimeType(
      std::string_view(initial_read_buffer.data(), read_result.bytes_read),
      request.url, head->mime_type,
      GetContentClient()->browser()->ForceSniffingFileUrlsForHtml()
          ? net::ForceSniffFileUrlsForHtml::kEnabled
          : net::ForceSniffFileUrlsForHtml::kDisabled,            // ← 默认 Disabled
      &new_type);
  head->mime_type.assign(new_type);
}
```

### 2.1 三步链

| 步 | 用什么路径 | 失败后果 |
| --- | --- | --- |
| **① 打开 + 读** | `path`（URL 里的路径）→ 我们的 `open` hook 会翻译 | 内容读到（所以能显示源码） |
| **② MIME 判定** | **`full_path` = `MakeAbsoluteFilePath(path)`（`realpath`）** | 若 realpath 失败（文件在真实 FS 不存在）→ `full_path` 为空 → `GetMimeTypeFromFile` **失败** |
| **③ fallback 嗅探** | `SniffMimeType(内容, request.url, …, kDisabled)` | 对 `file://` + `kDisabled`，**不会给出 `text/html`** → 最终 `text/plain` |

### 2.2 于是所有数据都能解释（含 Gaia）

| 场景 | `path` 在真实文件系统存在？ | `realpath` | `GetMimeTypeFromFile` | 结果 |
| --- | --- | --- | --- | --- |
| **我们 W2**：`/data/user/0/<host>/files/virtual/data/<inst>/files/x.html` | ❌ **不存在**（只是 guest 看到的路径） | 失败 | 失败 | sniffing 对 file:// 不给 html → **`text/plain`** |
| **W-c**：`Android/data/<host>/files/x.html` | ❌ 不存在 | 失败 | 失败 | `text/plain` |
| **W-d**：`/storage/emulated/0/<host>/x.html` | ❌ 不存在 | 失败 | 失败 | `text/plain` |
| **W-e**：`/storage/emulated/0/vsandbox/x.html` | ✅ **真实存在** | 成功 | `.html` → `text/html` | ✅ |
| **W14**：`/data/local/tmp/x.html` | ✅ 存在 | 成功 | `text/html` | ✅ |
| **Gaia W35a**：`/data/user/0/<gaia>/gaia/data/user/0/<guest>/files/x.html` | ✅ **真实存在**（Gaia 是路径镜像） | 成功 | `text/html` | ✅ |

**⇒ 决定性条件不是"路径里有没有包名"，而是「该路径在真实文件系统里是否存在」。**
（之前 W 系列归纳的"包名相关性"只是**表象**：含宿主包名的路径恰好都是我们的**合成/未落地**路径。）

### 2.3 这同时解释了"为什么内容读到了但格式不对"

- 内容：`open` 被我们的 hook 翻译 → 读到沙箱真实文件 ✅
- MIME：`realpath` 走 `readlink`/`lstat` 等，**我们的规则可能没有覆盖它**（或覆盖不一致）→ 失败 → 嗅探又被 `file://` 限制 → `text/plain`

**⇒ 这就是 H-A 的准确形态**：「改得不一致」—— `open` 翻译了，但 `realpath` 没翻译（或翻译结果不是带扩展名的真实文件）。

---

## 三、由此得出的修法（按成本排序）

| # | 修法 | 说明 | 成本 |
| --- | --- | --- | --- |
| **M5'** | **让 `getFilesDir()` 等返回真实存在的沙箱路径** | 最简单：路径真实存在 → realpath 成功 → 按扩展名 → `text/html`。**代价：路径含宿主包名**（与现状 vsandbox 等价暴露） | 小 |
| **M6'** | **让 `realpath` 也被正确翻译** | 保持合成/好看路径，但要求 `readlink`/`realpath` 的 hook 与 `open` 一致（把合成路径解析到沙箱真实路径） | 中（需确认 hook 覆盖 `realpath`/`readlink`，`realpath()` 在 bionic 里是 libc 函数，可能走 `__realpath`） |
| **M7'** | 用真实路径 + 用户态符号链接（`/data/user/0/<guest>` → 沙箱） | 需要创建符号链接（我们无权限写 `/data/user/0/`） | ❌ 不可行 |
| **M8'** | `content://`（FileProvider） | 完全绕开 file:// 的 realpath/嗅探（`ContentResolver.getType` 直接给） | 中 |

**关键洞察**：`M5'` 与现状的 vsandbox **在暴露面等价**（都含宿主包名），但 `M5'` 不需要外部化到共享存储 —— **内容可留在沙箱**，只是让 guest 看到**沙箱的真实路径**。

---

## 四、A 系列结论汇总

| # | 目标 | 结论 |
| --- | --- | --- |
| **A1** | file:// 的 loader | ✅ **`content/browser/loader/file_url_loader_factory.cc`**：MIME 用 **realpath 后的 `full_path`** |
| **A2** | `mime_util.cc` | ✅ `GetMimeTypeFromFile` 纯按扩展名 |
| **A3** | `aw_settings.cc` | ✅ `allow_file_access` 不进 `web_prefs`（作用点在 Java 侧） |
| **A4** | `aw_browser_process.cc` | ⏳ 抓到一半（代理抖动），但**已不再关键**：A1 已能解释全部现象 |
| A5/A6 | MimeTypeMap / FileProvider | 仅 M8' 方案需要 |

---

## 五、下一步

| 序 | 动作 | 类型 |
| --- | --- | --- |
| 1 | **探针加 E4 的等价实验**：在容器里对同一文件分别 `loadUrl` 用（a）合成路径（b）沙箱真实路径，看 MIME 差异 | 探针（不改容器） |
| 2 | 若 (b) 是 `text/html` → **M5' 成立** → 评估"让 guest 看到真实沙箱路径"的影响面 | 设计 |
| 3 | 若 (b) 也失败 → 查 `realpath` 是否被 hook 覆盖（`realpath`/`__realpath`/`readlink`） | 源码 + libcTrace |
