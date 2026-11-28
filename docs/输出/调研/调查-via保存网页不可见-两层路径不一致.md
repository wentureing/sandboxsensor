# 诊断：via 保存的网页"不可见"的真因 —— Java 层与 native 层路径不一致（2026-11-28）

## 一、现象

- 22:12 / 22:23 / 22:25 三次保存网页，**文件都真实 존재**（`vsandbox/mark.via/external_files/offline/` 下 3 个 `.mht`，585–676 KB，MHT 头完整）；
- 但 via 的**离线网页列表里看不到**；
- 用户假设"via 记录的路径被我们翻译影响，导致二次翻译后找不到" —— **成立**。

## 二、决定性证据（同一次操作、相差 4 毫秒）

| 时刻 | 事件 |
| --- | --- |
| 22:25:07.997 | `getExternalFilesDir(type=tabs)` → **`/storage/emulated/0/vsandbox/mark.via/external_files/tabs`** ✅ |
| 22:25:08.001 | via 数据库 `tabs.file_path` 写入 **`/storage/emulated/0/Android/data/com.nextvm.app/files/tabs/<uuid>`** ❌ |

**同一次保存动作里，Java 层拿到 vsandbox 路径，写进数据库的却是"宿主包名 + `files` 段"的路径。**

## 三、因果链（二次翻译 + 目标错位）

```
① via 的 tabs 路径来自 **native 层**（Environment.buildExternalStorageAppFilesDirs 之类），
   它按 uid→包名映射得到宿主包名 ⇒ /storage/emulated/0/Android/data/com.nextvm.app/files/tabs/x
        ↓
② 容器规则把它翻译（22:25 已生效）：
   /storage/emulated/0/Android/data/com.nextvm.app/  →  /storage/emulated/0/vsandbox/mark.via/external_files/
        ↓
③ 结果：vsandbox/mark.via/external_files/**files**/tabs/x   ← 多一层 files
        ↓
④ 而 getExternalFilesDir 返回的是：vsandbox/mark.via/external_files/tabs   ← 少一层 files
        ↓
⑤ 两处不是同一目录 ⇒ 读记录里的路径**找不到**文件 ⇒ 列表空
```

**与实测一致**：
- `vsandbox/mark.via/external_files/files/` 原本**不存在**（via 用宿主路径写 tabs 时被翻译到这个不存在的目录）；
- `getExternalFilesDir` 建的是 `external_files/tabs`（22:25 创建）；
- 沙箱 `sdcard/Android/data/mark.via/files/{offline,tabs}` 是 17:54/18:04 的**历史残留**（当时翻译目标还是沙箱）。

## 四、为什么"保存"成功但"可见"失败

| 动作 | 走的通道 | 落点 | 结果 |
| --- | --- | --- | --- |
| **写文件**（保存网页） | Java `getExternalFilesDir("offline")` → VirtualContext | `vsandbox/…/external_files/offline/` | ✅ 成功 |
| **记数据库**（tabs.file_path） | **native** Environment（宿主包名） | `Android/data/com.nextvm.app/files/tabs/x` | 被翻译到 `…/external_files/files/tabs/x` ❌ |
| **读列表** | 用数据库里的路径 | 上面那条错位路径 | ❌ 空 |

所以是**两条路径通道不一致**，不是保存失败。

## 五、修复方案（需迁移，用户确认后执行）

**根因是"少一层 `files`"**：native 侧的真机形状是 `Android/data/<pkg>/files/<type>`，
而 B 态 getter 给的是 `external_files/<type>`。

| 步骤 | 内容 |
| --- | --- |
| **1** | B 态 getter 的 `rel` 改为 `external_files/files[/type]`、`external_files/cache`（= 之前回退的 `325dbb8`，方向是对的） |
| **2** | **一次性迁移**：把 `external_files/{offline,tabs,favicons,…}` 移到 `external_files/files/` 下（否则已保存的 3 个 `.mht` 会"消失"） |
| **3** | 迁移必须**幂等**且只在 B 态首次生效时做一次（用标记文件，如 `external_files/.layout-v2`） |
| **4** | 迁移后两边统一到 `external_files/files/<type>`，与 native 路径（`Android/data/com.nextvm.app/files/<type>` 翻译后）一致 |

**风险**：迁移期间若有文件被占用（WebView 正在写），单个失败要跳过并记日志，不阻塞。

## 六、另一条更"根治"的路（备选，成本更高）

让 **native 层也返回 guest 路径**（`Android/data/mark.via/files/...`）而不是宿主路径 ——
即修 `Environment.buildExternalStorageAppFilesDirs` 的包名来源。
这需要 hook native 的 `Environment` 实现，风险明显高于方案五，**暂不建议**。

## 七、本次的实验道具（保留供验证）

| 位置 | 内容 | 用途 |
| --- | --- | --- |
| `vsandbox/<pkg>/external_files/offline/` | 3 个真 `.mht`（22:12/23/25） | 候选 A |
| `vsandbox/<pkg>/external_files/files/offline/探针B.mht` | 探针文件（22:27） | **候选 B**（native 路径翻译后的位置） |
| 沙箱 `sdcard/Android/data/mark.via/files/offline/` | 2 个旧 `.mht`（11:10/17:54） | 候选 C（历史残留） |

**判据**：修好之后，via 离线列表应显示 A∪B 的全部（迁移后合为一处）。
---

## 八、更正与最终修复（2026-11-28 22:3x）

### 8.1 更正：不是 native Environment

| 检查 | 结果 |
| --- | --- |
| via dex 是否含 `buildExternalStorageAppFilesDirs`（native Environment 的 API） | ❌ **不含** |
| via dex 是否含 `getOpPackageName` | ✅ 含 |
| 容器 `VirtualContext.getOpPackageName()` | 返回 `VirtualConstants.HOST_PACKAGE`（**宿主包名**，必要偏差：避免 AppOpsManager 校验抛错） |

⇒ 路径来源是 **Java 层 `Environment.getExternalStorageDirectory() + "/Android/data/" + getOpPackageName() + "/files/…"`**，
**不是** native Environment。

### 8.2 这条机制**早就有文档**（本次是"B 态重新引入同一个 bug"）

| 位置 | 内容 |
| --- | --- |
| `docs/架构/架构-native-hook覆盖不到Java层.md` §三（83–90 行） | 精确记录了上述拼接式，并指出"这条路 Java 层发起 → 需要 hook 才能改 → 但 hook 不到" |
| `NativeHookBridge.kt:492-510` 注释 | 写着 **"否则'保存到 A、从 B 读'，列表永远是空的"** —— 就是本次现象 |
| `NativeHookBridge.HOST_EXTERNAL_FALLBACK`（=true） | 历史修复：`<host>/Android/data/<host>/…` → guest 的 external 目录 |
| `PathKinds.kt:209` | 注释"宿主包名兜底的 from" |

**但**：`docs/计划/` 里**没有任何相关条目**（未纳入计划表）；库分类文档只到**库级**（`libandroid_runtime` 属 B 类），
没有"该库里哪个函数返回什么"的函数级追踪。

### 8.3 旧机制为什么一致、B 态为什么破坏

| 状态 | 保存落点 | 读取路径（翻译后） | 一致？ |
| --- | --- | --- | --- |
| 旧（`HOST_EXTERNAL_FALLBACK`） | `<sandbox>/sdcard/Android/data/<guest>/files/<type>` | `Android/data/<host>/files/<type>` → 同处 | ✅ 两边都是真机形状，**都带 `files`** |
| **B 态（修复前）** | `vsandbox/<guest>/external_files/<type>` | `Android/data/<host>/files/<type>` → `vsandbox/<guest>/external_files/**files**/<type>` | ❌ **差一层 `files`** |

### 8.4 最终修复（`34de226`）：**加精确映射，零迁移**

规则表是**最长前缀优先**（`core/path_rules.cpp` 的 `redirect_path` 取 `len` 最大者），
所以给 `<host>/files`、`<host>/cache` 加更长前缀即可压过根规则：

```
/storage/emulated/0/Android/data/com.nextvm.app/files/  →  /storage/emulated/0/vsandbox/<guest>/external_files/
/sdcard/Android/data/com.nextvm.app/files/              →  同上
/storage/emulated/0/Android/data/com.nextvm.app/cache/  →  /storage/emulated/0/vsandbox/<guest>/external_files/cache/
/sdcard/Android/data/com.nextvm.app/cache/              →  同上
```

（各带/不带尾斜杠两种变体，共 8 条，**只在该 guest 于内容目录外部化名单时注册**。）

**为什么优于"getter 补 files + 迁移"**：
- 不移动任何已保存文件（3 个 `.mht` 原地可见）；
- 不改 `getExternalFilesDir` 的现有返回值（不动已验证可用的行为）；
- 只是把"guest 自拼路径"的翻译结果对齐到 getter 的位置。
