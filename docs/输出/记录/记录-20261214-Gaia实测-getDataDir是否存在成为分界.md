# 记录：Gaia 实测（2026-12-14）—— `getDataDir()` 是否真实存在成为新的分界

> 探针 `1.22-43a3feb`（W 级 logcat，`W/WVP`），Gaia 内 pid 23668。
> 我们容器 `ad79f66`（`1.0.0-4b10bef versionCode=259`）。

---

## 一、Gaia 的关键结果（`W/WVP (23668)`）

| 项 | 值 |
| --- | --- |
| `CTX probe versionName` | `1.22-43a3feb versionCode=203` ✅（版本号机制生效） |
| `CTX container` | `unavailable (com.nextvm.app)`（Gaia 不叫这个，预期） |
| **W2 URL** | `file:///data/user/0/com.app.hider.master.pro.cn/gaia/data/user/0/com.sandbox.probe/files/wvprobe.html` |
| **W2 结果** | **`ct=text/html`, body = 渲染后的 `WVPAGE_OK`** ✅ |
| W35a | 同上形态 → **`text/html`** ✅ |
| W14 | `/data/local/tmp/...` → `text/html` |
| W18 | `/data/user/0/com.nextvm.app/files/wvprobe18.html` → `text/html` 但 `body=EMPTY`（Gaia 读不到别的容器目录） |
| W9 | `MimeTypeMap.getMimeTypeFromExtension("html") = text/html` |
| W10 | `URLConnection.guessContentTypeFromName("x.html") = text/html` |

### 1.1 Gaia 的 E 系列（`R|` 重放）

| 项 | 值 |
| --- | --- |
| **`E1.real`** | `.../gaia/data/user/0/com.sandbox.probe/files/wvprobe.html` exists=true；canonical=`/data/data/com.app.hider.../gaia/.../wvprobe.html` |
| **`E8.getDataDir`** | `.../gaia/data/user/0/com.sandbox.probe` **exists=true** |
| `E8.getDir(chrome)` | `.../gaia/data/user/0/com.sandbox.probe/app_chrome` exists=true |
| `E8.getFilesDir` | `.../gaia/data/user/0/com.sandbox.probe/files` exists=true |
| `E2`（写 `/data/user/0/com.nextvm.app/...`） | 全部 `write FAIL`（Gaia 没有这个目录）→ 无信息量 |
| `E7`（写 `/data/user/0/com.nextvm.app/files/...`） | `write FAIL` |

---

## 二、"URL 在 /data/ → text/plain" 被 Gaia **推翻**

Gaia 的 W2 URL 也在 `/data/user/0/<宿主包名>/...` 下，却是 **`text/html`**。
⇒ 之前的归纳（E2 的 8 个数据点）**不是充分条件**。

## 三、新的分界：`getDataDir()` 是否真实存在（H-M20）

| 场景 | URL 在 `/data/` 下？ | `getDataDir()` | MIME |
| --- | --- | --- | --- |
| **我们** W2/W4/W15/W16/W18、E2 的 5 条 | ✅ | **合成 `/data/user/0/com.sandbox.probe`（exists=false）** | **`text/plain`** |
| **我们** W19 (`/sdcard`)、W14 (`/data/local/tmp`)、E2 vsandbox | ❌ | 同上 | **`text/html`** ✅ |
| **Gaia** W2 / W35a | ✅ | **真实 `.../gaia/data/user/0/com.sandbox.probe`（exists=true）** | **`text/html`** ✅ |

**H-M20**：
> **URL 在 `/data/` 下 且 `getDataDir()` 为「不存在的合成路径」→ `text/plain`；**
> **URL 在 `/data/` 下 且 `getDataDir()` 真实存在 → `text/html`；**
> **URL 不在 `/data/` 下 → `text/html`。**

**⇒ 全部 15 个数据点（我们 8 + Gaia 3 + 对照 4）都符合 H-M20。**

### 3.1 与 v147 旧观察的冲突

v147 注释说「`getDataDir()` 返回沙箱 `appDir` 时 → `text/plain`」。**那是当时的观察**，
与 H-M20（真实 dataDir → text/html）相反。可能原因：v147 时沙箱 `appDir` 与 URL 的关系/布局不同。
**以当前实测为准，H-M20 待验证。**

### 3.2 机制猜测

Chromium / AW 在 `/data/` 开头的 `file://` 上会拿 `getDataDir()`（或 `getDir("chrome")` 之类的派生目录）做判断；
**当 `getDataDir()` 指向一个不存在的路径时，该判断坍塌 → 退回 `text/plain`**；
而 URL 不在 `/data/` 下时根本不进这段逻辑 → 正常按扩展名（`text/html`）。

---

## 四、下一步（容器侧 · 待验证）

| # | 做法 | 判据 |
| --- | --- | --- |
| **V-H20-a** | 在 **`exp/webview-h20`** 测试分支：让 `getDataDir()` 返回**真实存在的沙箱 appDir**（`.../virtual/data/<inst>`），跑同一 W2 | W2 变 `text/html` ⇒ **H-M20 成立** |
| V-H20-b | 若成立 → 同批核对 `ApplicationInfo.dataDir` 是否需同步（否则内部不一致） | 一致性 |
| V-H20-c | 回归：via（content 档）→ 不能回退；hook 计数/golden | 不回退 |

**⇒ 这是"容器可能也需要调整"的第一个有实测依据的候选**（不是 M5'/M6'，那两个已作废）。
**先探针验证不了（改不了 Context 实现），只能走容器测试分支。**

---

## 五、附：Gaia 与我们的其它差异（记录）

| 项 | Gaia | 我们 |
| --- | --- | --- |
| `getFilesDir()` | `.../gaia/data/user/0/<guest>/files` | `/data/user/0/com.nextvm.app/files/virtual/data/<inst>/files` |
| `getDataDir()` | 真实存在 | 合成（不存在） |
| `getDir("chrome")` | 真实存在 | `.../app_chrome`（真实） |
| `getExternalFilesDir(null)` | `/storage/emulated/0/Android/data/com.app.hider.../gaia/com.sandbox.probe/...` | 沙箱内 `.../sdcard/...` |
| 路径层级 | `<host>/gaia/data/user/0/<guest>/...` | `<host>/files/virtual/data/<inst>/...` |
