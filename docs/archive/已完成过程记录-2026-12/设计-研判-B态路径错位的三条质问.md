# 研判：B 态路径错位是"翻译不合理 / 白名单不合理 / 修复违背规则"吗（2026-11-28）

## 一、先把布局摆出来对比

| 真机 | 本容器（旧 A 态/沙箱） | **本容器 B 态（当前）** | 是否同构 |
| --- | --- | --- | --- |
| `/data/data/<pkg>/files/` | `<sandbox>/files/` | `vsandbox/<pkg>/files/` | ✅ 同构（只换前缀） |
| `/data/data/<pkg>/cache/` | `<sandbox>/cache/` | `vsandbox/<pkg>/cache/` | ✅ |
| `/storage/emulated/0/Android/data/<pkg>/**files**/<type>` | `<sandbox>/sdcard/Android/data/<pkg>/**files**/<type>` | **`vsandbox/<pkg>/external_files/<type>`** | ❌ **不同构：少了 `files` 段** |
| `/storage/emulated/0/Android/data/<pkg>/cache/` | `<sandbox>/sdcard/Android/data/<pkg>/cache/` | `vsandbox/<pkg>/external_files/cache/` | ❌ 少一层 `..`（根段被合并） |

**一句话**：`external_files` 这个名字把真机的 **`Android/data/<pkg>/`** 和 **`files/`** 两段**合并成了一段**，
于是"前缀替换"式翻译再也无法自动对齐。

---

## 二、问题 1：是我们的路径翻译不合理吗？

**机制合理，目标形状不合理。**

| 层 | 判断 | 理由 |
| --- | --- | --- |
| **翻译机制**（`redirect_path` 最长前缀替换） | ✅ **合理** | 它做的是"把 guest 视角前缀换成沙箱前缀"，语义清晰、可测（`lib_filter`/`path_rules` 都有 host 测试） |
| **翻译的必要性** | ✅ **必要** | guest 拼出的 `Android/data/com.nextvm.app/…` 在真机上是**容器自己的真实目录**，不翻译就等于让 guest 越权访问容器数据 |
| **B 态的映射目标** | ❌ **不合理** | 目标布局与真机**不同构**（`external_files/<type>` vs `Android/data/<pkg>/files/<type>`）⇒ 任何"guest 自拼路径"都会错位一层 |

**证据（本次）**：
- `getExternalFilesDir("tabs")` → `vsandbox/<pkg>/external_files/tabs`（前缀替换后的自然结果）
- guest 自拼 `Android/data/<host>/files/tabs` → 前缀替换 → `vsandbox/<pkg>/external_files/files/tabs`
- 两者差一层 `files`，**不是翻译算错，是两边布局本来就不同**

**⇒ 结论**：翻译没错；**错在"给 B 态选了一个与真机不同构的目录布局"**。

现在用的"最长前缀剥离 `files`"（`34de226`）是**补丁**：它让这一条路径对上了，但每出现一种新的自拼形状，都要再加一条特殊规则。

---

## 三、问题 2：是白名单专属配置不合理吗？

**白名单机制合理，但它现在缺两件配套设计。**

白名单（`[内容目录外部化名单]`）本身是对的：

| 好处 | 说明 |
| --- | --- |
| 控制影响面 | 只有 via 走 B 态，其他 guest 行为不变 |
| 可回退 | `CONTENT_ROOT_REMOVE` 一步回现状 |
| 与豁免/欺骗名单并列 | 语义清晰，配置驱动，不写死包名 |

**但它缺的两件事（本次都暴露了）**：

| 缺口 | 本次的具体后果 |
| --- | --- |
| **① 没有"布局版本号 + 迁移器"** | 我一度改了布局（补 `files` 段），已保存的文件就"消失"了 —— 因为持久化在**别处**（SQLite `tabs.file_path`、`SharedPreferences`）的旧路径不会跟着变 |
| **② 没有"白名单可切换"的路径契约** | guest 的数据库里存的是**绝对路径**。若以后把 via 移出白名单，翻译目标又从 vsandbox 变回沙箱 ⇒ 同一批记录再次失联。**即：白名单不是"可随意切换的开关"，它是"带持久化副作用的迁移"** |

**⇒ 结论**：白名单机制不是不合理，而是**被当成"无副作用开关"用了**。正确做法是：
> 布局变更 = 一次**迁移**（幂等、带版本标记），而不是"改一行 rel 就完事"。

---

## 四、问题 3：修复是否违背"沙箱控制读写、允许 WebView 知道真路径"？

**不违背，四项检查全过。**

| 检查项 | 本次修复（`34de226`） | 判定 |
| --- | --- | --- |
| **读写是否仍在沙箱内** | `<host>/files/<type>` → `vsandbox/<pkg>/external_files/<type>`（仍在 vsandbox，按 guest 分目录） | ✅ |
| **是否让 guest 越过沙箱** | 否。所有映射目标都在 `vsandbox/<pkg>/` 下 | ✅ |
| **是否让 WebView 拿到真路径** | 是。vsandbox 是**真实存在**的路径，Chromium 可直接读（这正是 B 态的初衷） | ✅ 符合 |
| **是否按 guest 隔离** | 是。路径含 `<pkg>`，不同 guest 互不可见 | ✅ |

**额外收益**：修复同时**堵住了一个泄漏面** ——
`getOpPackageName()` 返回宿主包名 ⇒ guest 拼出 `/storage/emulated/0/Android/data/com.nextvm.app/…`。
若不翻译（或漏翻译），guest 就**直接落到容器自己的真实外部目录**（越权）。
`HOST_EXTERNAL_FALLBACK` + 本次的 `files`/`cache` 精确规则，把它稳定地关进 vsandbox。

**⇒ 结论**：修复**在规则之内**，而且强化了规则（减少了"guest 触到容器真实目录"的可能）。

---

## 五、综合研判与建议

| 问题 | 结论 |
| --- | --- |
| 1. 路径翻译不合理？ | **机制合理**；不合理的是 **B 态目录布局与真机不同构**（`external_files` 合并了两段） |
| 2. 白名单专属配置不合理？ | **机制合理**；缺 **布局版本化 + 迁移器**，且白名单被当成"无副作用开关"（实际有持久化副作用） |
| 3. 修复违背白名单规则？ | **不违背**，四项检查全过，还顺带堵了"guest 触到容器真实目录"的泄漏 |

### 建议的收敛路径（分两步，不混在一起）

| 步骤 | 内容 | 收益 |
| --- | --- | --- |
| **短期（当前）** | 保留 `34de226` 的"剥离 `files`"补丁 | 立即可用、零迁移 |
| **中期（推荐）** | 把 B 态布局改成**与真机同构**：`vsandbox/<pkg>/external_data/` 对应 `Android/data/<pkg>/`，其下 `files/<type>`、`cache/`。**配一次性幂等迁移**（标记 `external_files/.migrated-to-external_data`），迁移完删掉"剥离 `files`"的特殊规则 | 翻译天然对齐，**不再需要任何特殊规则**；布局与真机同构也让"检测面"更小 |
| **长期** | 引入"布局版本号 + 迁移器"通用机制；任何布局/白名单变更都走它 | 避免"改一行 rel 导致存量路径失联"复发 |

### 一个必须写进计划的认知

> **白名单（内容目录外部化）不是"开/关"开关，而是一次"带持久化副作用的迁移"。**
> 因为 guest 会把绝对路径写进 SQLite / SharedPreferences / WebView 数据目录，
> 切换或改布局后，这些记录不会自动更新。**任何一次 B 态布局变更，都必须同时交付迁移器。**
