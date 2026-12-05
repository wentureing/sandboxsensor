# 错误结论归档：2026-12

> 规则 2：被推翻的结论**不删**，移到这里并登记「原结论 / 被什么推翻 / 现在看哪里」。

## 2026-12-05：`getPackageName()` 与 bind 时机（一轮写了 15 份重叠文档，其中多份结论是错的）

**背景**：为"guest 的 `getPackageName()` 返回宿主"这一个问题，一轮内写了 15 份文档。
按项目规则 23（2026-12-05 新增），重叠部分已合并进两份架构文档，其余归档于此。

### 一、错误结论清单

| # | 原结论 | 被什么推翻 | 现在看哪里 |
| --- | --- | --- | --- |
| **1** | "这是容器缺陷：`getPackageName()` 未替换" | `VirtualContext` **覆盖了** `getPackageName()`；三类组件（Activity/Service/Provider）里只有 **`Application`** 的 `mBase` 没换 | `架构/架构-进程名与包名身份模型.md` §6.2 |
| **2** | "`onActivityPreCreate` 早退跳过 `wrapActivityContext`" | 加 `preCreate SKIP` breadcrumb 后**没出现** ⇒ 早退未触发 | 同上 §七 表格第 2 行 |
| **3** | "`wrapActivityContext` 抛异常被 `runSafe` 吞" | 加 4 出口 breadcrumb 后 **`OK` 出现** ⇒ 成功执行 | 同上 §七 表格第 3 行 |
| **4** | "传进 `wrapActivityContext` 的 `packageName` 是宿主" | 加 `pkg=` 后是 **`com.sandbox.probe` / `mark.via`** | 同上 §七 表格第 4 行 |
| **5** | **"Provider.onCreate 期间 `getPackageName()` 返回宿主 ⇒ 探针 `J26` 是假 ok"** | **读的是上一轮的残留报告文件**（只删了 `probe-report.json`，没删 `probe-report-provider.json`）。两份**同 pid** 的报告显示 Provider 的 ctx **一直是 `VirtualContext`** —— `initContentProviders` 传的是 `virtualContext` 而非 `application` | 同上 §6.2 表格第 4 行 |
| **6** | "`Application.getPackageName()` 是宿主是因为 wrap 太晚；wrap 前移修好了 Provider" | Provider 从来没错；wrap 前移修的是 **`Application.onCreate` 期间的 `getPackageName()`** | 同上 §6.3 |
| **7** | "`Report.env` 的 `ctx` 不是被 wrap 的 Activity 实例（可能是两个 Activity）" | 方向对了但原因错：**`ctx` 是 `ProbeApplication`**（Provider 入口），不是"两个 Activity" | 同上 §七 表格第 5 行 |

### 二、根因性错误的共同成因（三条，值得记住）

| # | 成因 | 具体 |
| --- | --- | --- |
| **1** | **读了残留文件** | v204 只删 `probe-report.json`，`probe-report-provider.json` 是上一轮的 → 得出"Provider 用宿主路径"的错误结论。**正确做法：跑前把两份都删，并核对 `pid`/`uptimeMs` 一致** |
| **2** | **把 Timber 当日志主通道** | `preCreate` 早退、`wrapActivityContext` 失败都只打 `Timber`，guest 进程里被 ROM 吞 → 看不见就以为"没发生"。**正确做法：判定需要的证据必须落 breadcrumb 文件**（用户 2026-12-05 原话：「日志主要给容器可见，能输出就行」+ 判定用文件） |
| **3** | **没有先读全 AOSP 与全代码** | 前四轮都在同一个错误假设下打转（"env 来自 Activity"）。若第一次就读 AOSP 的 `ContextWrapper.getPackageName()` 实现，可直接推出"wrap 成功 ⇒ 必返回 guest"，从而转向"实例身份" |

### 三、被移动的文档（原路径 → 本目录）

| 原路径 | 处置 |
| --- | --- |
| `docs/输出/记录/记录-20261205-v202-pkg正确但仍返回宿主.md` | **归档**（结论 #4 被推翻） |
| `docs/输出/记录/记录-20261205-v204-ApplicationWrap生效与bind时机.md` | **归档**（结论 #5/#6 被推翻） |
| `docs/输出/记录/记录-20261205-getPackageName真因-探针双入口.md` | **归档**（结论 #7 部分错，但"探针双入口写同一文件"这条是对的，已并入 `架构-进程名与包名身份模型.md` §6.6 与 §七） |
| `docs/输出/调研/审计-getPackageName完整链条-20261205.md` | **归档**（AOSP 链条结论已并入身份文档 §6.1） |
| `docs/输出/调研/调研-LoadedApk可见性与VAM职责与启动路径修正-20261205.md` | **归档**（LoadedApk 可见性已并入 §6.4；"非 stub 路径"说法错，`LAUNCH_ACTIVITY` 本就走 stub） |
| `docs/输出/调研/调研-Application篡改技术与AOSP对照-20261205.md` | **归档**（已并入 `架构-两条bind路径的由来.md` §9.1） |
| `docs/输出/调研/分析-惰性bind缺陷与修复-20261205.md` | **归档**（已并入 §7.4 / §8.1） |
| `docs/输出/调研/分析-mAllApplications与惰性bind溯源-20261205.md` | **归档**（已并入 §7.2 / §8.2） |
| `docs/设计/讨论-Provider篡改与bind时机-20261205.md` | **归档**（已并入 §9.4） |
| `docs/设计/讨论-深入模拟AOSP的可行性与代价-20261205.md` | **归档**（已并入 §9.2 / §9.3） |
| `docs/设计/讨论-惰性理由与性能与多实例-20261205.md` | **归档**（已并入 §7.3 / §10） |
| `docs/输出/记录/记录-20261205-bind机制改动清单-20261205.md` | **归档**（已并入 §8） |
| `docs/输出/记录/记录-20261205-via离线页面路径修复机制.md` | **归档**（`assets` 链已并入身份文档 §6.3；"assets 被修复"的真实原因是 `getPackageName()`） |

### 四、**保留**的两份（与旧文档不重叠）

| 文档 | 为什么不合并 |
| --- | --- |
| `docs/输出/调研/调研-插桩与样本是否该用框架取代-20261205.md` | 主题是"1167 处插桩 + 107 项样本是否该换框架"，**没有任何旧文档覆盖** |
| `docs/输出/记录/记录-20261205-彻底卸载流程与干净基线.md` | 主题是"彻底卸载的操作步骤 + 干净基线数值"，属操作流程；**且补上了 AGENTS.md 没写的 `/storage/emulated/0/vsandbox` 这一条** |
