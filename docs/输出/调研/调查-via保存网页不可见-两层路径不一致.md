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
