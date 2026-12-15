# 计划（`docs/计划/`）—— 滚动更新

> 回答：**接下来做什么、什么顺序**。
> **滚动更新**：做完的条目直接删掉（证据留在 `docs/输出/`，已结案计划移到 `docs/archive/已完成计划-2026-12/`）；
> 这里只保留「现在还要做的」。**最近更新：2026-12-15**。
> 事实基线：`../现状/README.md`、`../现状/容器能力清单与回归方法.md`；
> 规则/流程见 `../../AGENTS.md`；当前状态见 `../../STATUS.md`。

---

## 一、现在做（12-15）

| 序 | 任务 | 层 | 判据 |
| --- | --- | --- | --- |
| 1 | **实机验证**：装 `container #282`（`a232166`）+ `probe #116`（`313d2ac`，W45）→ 跑 W45（容器/宿主对照） | 真机 | `w45-result.txt`：白名单前 `getPackageInfo` 为 null / 未白名单 start 显示 `not installed in sandbox`；临时加白名单后变真实值并恢复原配置 |
| 2 | **deepseek 白名单复测**：给 deepseek 实例写 `visibleHostPackages=["com.tencent.mm"]` | 真机 | 启动不再 NPE（崩溃见 `../输出/调研/调研-20261215-deepseek启动路径建模.md`） |
| 3 | **S4d `PackageListPolicy`** | binder | 拆出 installed/uid/权限查询；`PackageManagerProxy` ≤ ~250 行；`module-test` 绿 |
| 4 | **路径系统收尾** | native/Kotlin | 删旧 `path_rules::is_path_hidden(HiddenSet,…)`（无生产调用）；`libTranslate=1` 下 W40 验证 libmonochrome 翻译对 W2 的影响 |
| 5 | **探针/文档同步**：W43–W45 说明、golden README、`册-测试与CI.md`、`操作-单轮开发测试流程.md` | 文档 | 文档与 CI 实际结构一致 |

## 二、排在后面

| 任务 | 备注 |
| --- | --- |
| **日志系统重构** | 主线之后；先 release 产物残留实测；统一门面 + inline/lambda 懒求值 |
| **`readlink` 返回形态** | 不紧急（排在路径系统后） |
| **`PackageManagerProxy` S5 收尾 / `PmTracer` 上线** | 已有（S4a）；按需接入 |
| **WebView `file://` MIME** | 未解决（两条出路都没做）；根因线索：`../计划/计划-WebView本地根因-ContextUtils-20261214.md` |
| **`native` `bridge/` 归一（R2-7）** | 不紧急（用户 2026-12-14 定）；见 `计划-重构阶段任务总表.md` |
| **CI 并行与耗时** | 已试单 job + Gradle `--parallel`（`module-test` 通过）；容器构建可试「只编 arm64」/合并 gradle 调用（见下「已讨论」） |
| **`P2-3 VirtualEngine` 收口 / golden 废弃准备** | 见 `计划-重构阶段任务总表.md` |
| **`U4 androidId` / `U5·U6` / `F6 maxMemory` / `U2 dl_iterate_phdr` / `U1 maps 黑名单`** | 见 `计划-下一轮优先级-20261211.md`；部分已被 Gaia 对照削弱优先级 |

## 三、暂缓 / 需决策

| 项 | 状态 |
| --- | --- |
| **M2 调查**（Chromium `file://` MIME 读哪个目录） | 用户要求暂缓 |
| **A4 `dataDir.exists=false`** | 方向依赖 M2 |
| **多实例**（同包两份互串） | 用户 2026-11-25 暂缓 |
| **跨进程文件选择器** | 未接管（仅计划） |
| **NIO（`java.nio.file.Files`）** | 暂不实现（仅 `nio2_hooks.cpp` 骨架） |
| **设备伪装 / 网络策略接线** | 暂不执行（`计划-设备伪装与网络策略接线（暂不执行）.md`） |
| **路径规则预解析 / 路径冷热优化** | 暂不执行（各自文件标了「暂不执行」） |
| **CI 门禁 G1/G2/G4**（`ref` 必填 / 白名单 / 产物名断言） | 待决策（`../设计/设计-分支治理与CI门禁-20261213.md`） |

## 四、计划文档索引

| 文档 | 内容 |
| --- | --- |
| `计划-重构阶段任务总表.md` | R1–R4 + DoD、剩余重构批次 |
| `计划-第二阶段-进程与生命周期治理.md` | 进程/生命周期治理 |
| `计划-virtualization分包与层次迁移.md` | virtualization 分包 |
| `计划-启动链已知缺陷（重构后修复）.md` | 启动链缺陷清单 |
| `计划-黄金测试与覆盖率提升.md` | golden 与覆盖率 |
| `计划-探针重构与WebView兼容测试-20261213.md`、`计划-探针WebView部分整理-20261213.md`、`计划-WebView测试清单-20261213.md` | 探针/WebView 相关计划 |
| `计划-WebView本地根因-ContextUtils-20261214.md` | WebView 本地文件根因（ContextUtils） |
| ~~`计划-容器WebView-M5M6-20261213.md`~~、~~`计划-下一轮优先级-20261211.md`~~ | **已归档**（作废/历史快照）→ `../archive/已完成计划-2026-12/README.md` |
| `计划-SDK行为测试靶.md` | SDK 行为测试靶（未做） |
| `计划-下一轮优先级-20261211.md` | 12-11 的优先级快照（历史参考） |
| `计划-patch损耗优化.md`、`计划-patch完成信号与库级同步.md`、`计划-native-L6-触发与白名单.md` | native patch / 加载监视 |
| `计划-动态代理转交与AOSP源码获取规范.md` | 工具规范 |
| `计划-路径规则预解析成表（暂不执行）.md`、`计划-路径冷热优化（暂不执行）.md` | 暂不执行 |
| `计划-设备伪装与网络策略接线（暂不执行）.md` | 暂不执行 |
| `计划-语义等价重构清单.md`、`计划-拆分进度与顺序.md`、`计划-大文件拆包与职责导出.md`、`计划-B4-4剩余批次边界.md`、`计划-ActivityThreadHook与Binder语义重构.md` | 重构拆分清单 |
| `计划-CI并行与耗时优化.md` | CI 并行/耗时 |
| `计划-接管后下一步（L1修复 + B4-4f-g-h）与测试计划.md` | 历史计划 |
| `验收与流程.md` | **指针**（已并入主题册，见 `../README.md`） |
| 旧滚动版 README（2026-12-13） | 归档：`../archive/已完成计划-2026-12/计划-README-20261213-归档.md` |
