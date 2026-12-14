# 计划：WebView 本地文件异常 —— ContextUtils / Application 根因验证与修复（2026-12-14，**只计划，不编码**）

- 一句话：**先证伪/证实「WebView 内部看到的 Application/Context 不是 guest（是容器 com.nextvm.app）」这一条**，再决定改不改容器；目标是把 via 本地 HTML 的 `text/plain` 修回 `text/html`（W2/W3），为最终拆掉 via 的"内容外部化"后门铺路。
- 关联：`../输出/记录/记录-20261214-三组实测-H-M20与形态与settings全被否.md`、`../输出/记录/记录-20261214-Gaia实测-getDataDir是否存在成为分界.md`、`../现状/现状-Gaia结果证明力评估-20261214.md`、`../archive/已完成过程记录-2026-11/记录-Gaia内WebView对照-W2正常与容器差异.md`（根因推断原文）。
- 状态：**待用户确认**（不编码；确认后按 P0 → P1 →（有条件）P2 执行）。

---

## 一、为什么是这条假设（证据回顾）

| 证据 | 说明 |
| --- | --- |
| 网页（http/https）加载正常、**只有本地 `file://` 异常** | 异常集中在 file URL 的 MIME 判定 + `android_asset` 两条，都走 WebView 的 Java 侧 `AndroidProtocolHandler` |
| 我们 `.html` 与 `.txt` 都 `text/plain`（W16）；Gaia `.html`→`text/html`、`.txt`→`text/plain` | 我们**不是按扩展名**判 MIME，而是"嗅探失败回落 `text/plain`"；Gaia 是正常按扩展名 |
| 我们 W3（`file:///android_asset/`）`Unable to open asset URL`、Gaia 正常 | 与 W2 同源：指向 `ContextUtils.getApplicationContext()`（asset 用它的 AssetManager） |
| E1/E2/E4/E7/H-M20/webviewDataDirFake 全否（12-14） | 已排除：realpath、路径形态/Second-dir、`getDataDir` 合成、WebSettings |
| 我们 v138 已让 `ActivityThread.currentApplication()` → guest（W32） | 但 **Chromium 自己的静态 `ContextUtils.sApplicationContext` 没验过** —— 它是 WebView 初始化时缓存的 |

**假设 H-CTX**：WebView 初始化时缓存进的 `ContextUtils.sApplicationContext` 是**容器 Application**（或 guest `VirtualContext` 的 assets 不是 guest 的）⇒
`AndroidProtocolHandler.openAsset()` 拿不到 guest assets（W3 失败）＋ file URL 的 MIME 走 `AndroidProtocolHandler.getMimeType` → `URLConnection.guessContentTypeFromStream`（HTML 无魔数 → null → text/plain）（W2/W16 失败）。
**Gaia 行** = Gaia 处 WebView 初始化拿到的是 guest 的 Context/Application。

## 二、阶段（先验证、后动手）

### P0 —— 探针验证（零风险；只改探针）
| 项 | 内容 |
| --- | --- |
| 做 | 把探针里一直没跑成的 **W31 `probeContextUtils()`** 补通（原来反射 `org.chromium.base.ContextUtils` 撞了混淆类） |
| 做法候选 | ① 仍是 `Class.forName("org.chromium.base.ContextUtils", false, webViewClassLoader)` 但**逐字段扫**而不是按名取；② 走 `webView.getWebViewProvider()` / provider 的 Context；③ **间接证据兜底**：读 WebView 使用的 Context 的 `getAssets()` 是否含 probe 自己的 asset 文件（如 `wvprobe.html`），对比 guest Application 的 assets |
| 输出 | `W31 ctx packageName/class/getFilesDir`、`W31b webview-context packageName`、`W31c assets 含否` |
| 判据 | `packageName == com.nextvm.app` ⇒ **H-CTX 成立**；`== com.sandbox.probe` ⇒ H-CTX **否**（转查 assets 身份/资产目录） |

### P1 —— 探针侧补充对照（零风险）
- `ActivityThread.currentApplication().getPackageName()`、`getApplicationContext().getPackageName()`、`webView.getContext().getPackageName()` 三个放同一屏对比（现在只测了 class）。
- 记录 W3 的完整错误文本（`Unable to open asset URL` 的 url/路径）。
- **不要**用 getprop/黑盒猜；只看 guest 视角的值。

### P2 —— 容器修复（**有条件**：仅当 P0 证实 H-CTX；走 `exp/webview-ctx` 测试分支，单独变更文档 + 回退）
候选（按风险从低到高，届时选一种，先讨论）：

| 选项 | 做法 | 风险 / 备注 |
| --- | --- | --- |
| **A 时机对齐**（首选讨论） | 检查 `v138` 替换 `ActivityThread.currentApplication()` 与 **WebView 首次初始化**的先后：若 `WebViewWarmup`/容器预热在 guest Application 绑定前就碰了 WebView ⇒ 把预热推迟 / 改用 guest 的 Application | 影响所有 guest 的启动顺序（R2 初始化窗口）；需要时钟/面包屑证据 |
| **B 纠正静态** | 在 guest Application 绑定后、WebView 初始化前，把 `ContextUtils.sApplicationContext` 设为 guest Application | 历史归档（`archive/错误结论-2026-11/20261124-webview-file-delegate.md`）曾否决（"会让 ContentResolver/SP/DB 路径一起变"）；**v138 后 guest Application 已是 ProbeApplication，需重新评估"成组一致性"** |
| **C 不修上下文** | 改走 `content://`（FileProvider）或 `shouldInterceptRequest` 代读（V5-f） | 需要 `WebView.loadUrl`/ArtMethod 级 hook；成本高，作为 B 失败时的退路 |

### P3 —— 修复后验证（真机；探针 + 应用）
- W2 `text/html`、W3 `ASSET_OK`（或至少 W2 修好）、W16 仍按扩展名；探针 `all` 失败集合**不新增**（已知 J26/J27/N11/P28）。
- via：主页（本地）正常、离线网页保存/打开正常、上网正常。
- `[Dbg/native] hook stats` / `golden` 不变；`getDataDir`、`getFilesDir` 路径不变。

### P4 —— 拆后门（**只在 P3 全绿后**，另立计划）
- 评估把 via 的内容目录从 `/storage/emulated/0/vsandbox/<pkg>`（content 档）退回沙箱私有目录；
- 判据：W2/W3 在沙箱私有路径下 `text/html`；`via` 功能不回退；其它 app 读不到（隔离恢复）。

## 三、影响范围（预计，均为计划，未改）

| 位置 | 阶段 | 改动类型 |
| --- | --- | --- |
| `probe/.../WebViewProbeActivity.java`（W31 反射） + `wv/WvContextProbes.java`（新） | P0/P1 | 修改/新增（探针只观测） |
| `probe/src/test/resources/expected_probe_ids.txt` / `docs/输出/探针-检测项清单.md` | P0 | 若新增 id，走 `check-probe-ids --write` |
| 容器 `core/virtualization/.../GuestApplicationBinder.kt` / `VirtualContext.kt` / WebViewWarmup | **P2（待定）** | 只在确认 H-CTX 之后另立 `docs/输出/变更/` |
| 文档：`现状/现状-Gaia结果证明力评估-20261214.md`、`输出/记录` | 全程 | 追加 |

## 四、风险与回退

| 风险 | 处置 |
| --- | --- |
| W31 反射混淆类再次失败 | 用 W31b/W31c（provider context / assets 含否）间接判；仍不行就停在该步、报告 |
| 改初始化顺序影响所有 guest | P2 只在测试分支 + 开关默认为关；A/B 对照 |
| 改 `ContextUtils` 引起 WebView 内部 SP/DB 路径变化 | 先做"只观测"（把值打出来），确认是否本来就被容器 VirtualContext 接管 |
| 回退 | 探针改动单 commit `revert`；容器改动 `git revert <sha>`（测试分支，不合并 main） |

## 五、不做什么

- 不改 `targetSdkVersion`（<28 才开 sniff 是反模式，且影响全局）。
- 不给 via 再加新例外；**不先拆后门**。
- 不靠 getprop/日志猜；判定看探针文件（`wvprobe-result.txt` / `probe-report.json`）。
- 不在探针里加 hook 改容器行为（探针只观测）。

## 六、执行顺序与判据

```
P0 探针 W31/31b/31c → 出值
   ├─ = 容器 com.nextvm.app ⇒ H-CTX 成立 → P2 选型（A 时机 / B 静态）→ P3 → P4
   └─ = guest com.sandbox.probe ⇒ H-CTX 否 → 改查 assets/资源 + 其它入口，回到讨论
```
