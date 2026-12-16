# 计划（`docs/计划/`）—— 滚动更新

> 回答：**接下来做什么、什么顺序**。
> **滚动更新**：做完的条目直接删掉（证据留在 `docs/输出/`，已结案计划移到 `docs/archive/已完成计划-2026-12/`）；
> 这里只保留「现在还要做的」。**最近更新：2026-12-15**。
> 事实基线：`../现状/README.md`、`../现状/容器能力清单与回归方法.md`；
> 规则/流程见 `../../AGENTS.md`；当前状态见 `../../STATUS.md`。

---

## 〇、最新目标（2026-12-15 晚，三方对照之后）

> 判定依据：`../输出/记录/记录-20261215-三方设备指纹对照-宿主容器Gaia.md`（探针 `272fd0f`，宿主/容器/Gaia）；
> `../设计/设计-项目设计理念.md` 理念 4「行为真实」。

1. **环境一致性 = 三方同构**：guest 看到的「路径 / 身份 / 包可见性 / 权限状态」都要与真机普通 app 同构；
   真机抛异常 → 容器抛同类异常；真机返回 null → 才返回 null；**不许“更安全地吞掉/返回 null”**（理念 4）。
2. **设备标识按 AOSP 分三类处理**：A 公开可读（`Build.*` 继承、`ANDROID_ID` derive）；B 系统锁死（Telephony IMEI/IMSI 等 → 应 `SecurityException`）；
   C 厂商 OAID 通道（MSA/华为/OPPO/三星/中兴/魅族/努比亚/vivo）→ **各厂商正确入口已联网核对**（vivo=`ContentResolver.query(content://com.vivo.vms.IdProvider/IdentifierId/OAID)`，不是 bindService）；本机宿主 shell 已证 `com.vivo.vms` provider 可 query 出 64 位 OAID（`persist.sys.identifierid.supported=1`）；新探针 `OaidProbe` 三方重测中。
3. **包可见性四层模型**（已实现）：宿主全局包名 `packages-global.json` + 容器内部包 + guest 配置（`package-config.json`）+ 全局白名单；
   guest 查询 = 宿主全局包名 + 内部包 + guest 配置；跨容器调用受 guest 白名单 / 全局白名单约束（guest 的 `hiddenHostPackages` 可压过全局白名单）。
4. **WebView `file://` MIME + via 目录后门**：同一根因（路径真实性）；修则同时拆后门。
5. **deepseek 启动 NPE**：`getPackageInfo(com.tencent.mm)` 已能返回真实值，但 NPE 仍在 → 需查设备标识/初始化链（AmTrace 已能看到全量 AMS 调用）。

### 〇·1 对照「还需要实现的部分」（按差距，**重点**）

| # | 差距（容器 vs 真机/Gaia） | 现状（代码） | 目标 | 证据 |
| --- | --- | --- | --- | --- |
| **1** | **`telephony.getImei/getDeviceId/getImei(slot)`**：真机/Gaia=SecurityException；容器=**null** | `SystemServiceProxyManager` 仍走旧回落（`getDeviceProfileForPid` 空表→原调用），且部分分支返回 null；**策略骨架 `DeviceIdentifierPolicy`（`2fa216e`，`TODO`）已落** | 按 AOSP：Android 10+ 普通 app 抛 `SecurityException`（同 type/文案）；`mode=null reason=api29-lock` 日志 | 三方对照 §二·补 |
| **2** | **`telephony.getMeid`**：真机/Gaia=SecurityException；容器=**返回值** `len14:58****59` | 未接批次 III（同上骨架已落） | 同上（同样抛异常，不给值） | 同上 |
| **3** | **`Build.getSerial()`**：真机/Gaia=SecurityException(uid…)；容器=`IllegalArgumentException: Invalid callingPackage or callingPackage does not belong to caller's uid` | PackageManager 身份校验（callingPackage/uid）未一致 | 与真机同异常类型/文案 | 同上 |
| **4** | **`ANDROID_ID`**：Gaia 独立（`57…17`）、容器=宿主（`91…0d`） | `ContentResolverProxy.setSettingsOverride` **无调用者**；`IdentitySpoofingEngine` 只 `initialize()`；**批次 I 骨架已落**（`DeviceIdentity`/`IdentityFile`/`DeviceIdentityDeriver`/`GuestProcessIdentity`，`2fa216e`；`TODO` 未实现；`bindApplication` 已挂 `install` 占位；`CmdReceiver` 已有 `IDENTITY_GEN/SHOW/SET` 占位） | 按设计：`GuestProcessIdentity`/落盘 `identity.json` + `setSettingsOverride(instanceId,"android_id", derive)`（默认 derive，可 host） | 同上 |
| **5** | **运行时权限状态**：宿主/Gaia `READ_PHONE_STATE/READ_PHONE_NUMBERS`=granted；**容器全 denied** | `checkSelfPermission` 代理口径未与宿主同构（A2 降级记录）；**策略骨架 `GuestPermissionPolicy` 已落**（`TODO`，未接 `VirtualPermissionManager`） | guest 权限视图与宿主一致（或按开关） | 同上 |
| **6** | **`networkType`**：宿主/Gaia=20；容器=**13** | telephony 代理未覆盖/返回不同 | 与真机同值 | 同上 |
| **7** | **`WifiInfo.getMacAddress()`**：宿主（无权限）=SecurityException；容器/Gaia=返回 `02:00:…` | 权限声明差异 + 无权限门控 | 权限语义对齐（无 `ACCESS_WIFI_STATE` 应异常；有则返回 02:00:…） | 同上 |
| **8** | **包可见性过宽**：容器三者皆可见（wechat/webview/via）；宿主探针全 NameNotFound；Gaia 仅 webview/via 可见 | 四层模型 `hostPackages` 全部可见 | **已确认允许（设计选择）**：见 `记录-20261215` 用户口径「guest 查询 = 宿主全局包名 + 容器内部包名 + guest 配置 … 现阶段是有意的」；不再作为缺陷（文档已写明） | 同上 |
| **9** | **厂商 OAID 通道**：旧探针裸 Intent bind 被拒 → **调用不对**；vivo 正确入口 `query(content://com.vivo.vms.IdProvider/IdentifierId/OAID)`；**三方（宿主/容器 `48ca717`/Gaia e5f7480）均 `len64:e8****b4`**；AAID 宿主=Gaia `ad****c3`，容器 `28****1b` | 探针 `Oaid*Step` 正确入口 + `<queries>`；容器无需补 OAID（透传即真机行为） | 剩：AAID 容器差异、容器 `sign.sha1=(none)`、`perm.asus=0`（声明即授）、`wifi.mac`（容器返 02:00… vs 真机 SecurityException）、容器异常文案缺方法名前缀（`getImeiForSlot:`/`getMeidForSlot:`/`getDeviceId:`）、Gaia 本次 `ANDROID_ID`=宿主 | `../输出/记录/记录-20261215-三方设备指纹对照-宿主容器Gaia.md` §5.6 |
| **10** | **WebView `file://` MIME ❌ + via `/storage/emulated/0/vsandbox/<pkg>` 后门仍在** | 未修（getDataDir 合成→text/plain；后门为 workaround） | 见 `../计划/计划-WebView本地根因-ContextUtils-20261214.md`（A/B/C 三选一；P4 拆后门） | `../记录/记录-20261214-*` |
| **11** | **deepseek 启动 NPE**（`oz6.H0` 读 `oz6.s` 为 null） | 包可见性已修（getPackageInfo 真实返回）但仍崩；AmTrace 看到设备 ID 链全空 + `getHistoricalProcessExitReasons` DUMP 拒绝 | 先做 #1–#5 的标识/权限对齐 → 复测；不行再 baksmali/对照 | `../输出/调研/调研-20261215-deepseek启动路径建模.md`、记录 12-15 |
| **12** | **`PackageManagerProxy` 拆分（S4d）** | `PackageListPolicy` 尚未拆（proxy 455 行） | 拆完 ≤ ~250 行 | 设计文档 S4 |

### 〇·2 已经做完（不要再做）

- W45 包白名单 + 跨包启动门（容器 `793cbd0` 真机验证：未白名单 start → `not installed in sandbox`；白名单后放行；配置恢复）；
- 四层包可见性模型（`packages-global.json` + guest `package-config.json` + 虚拟包可见性 + 全局白名单）；旧配置结构不迁移（直接重写新空模板）；
- 探针设备指纹全量快照 + 厂商 OAID 通道探测（默认 Activity，W 级 logcat；`272fd0f`）+ 三方对照记录；
- CI：`module-test` 单 job `build-and-test`（Gradle `--parallel --max-workers=8`，一次缓存 restore）；容器构建同参数；
- 计划目录 11 月旧计划归档/废弃；`STATUS.md` / `README.md` / `计划/README.md` 重写；`AGENTS.md` 同步 CI 并行/代理异常/复用脚本/探针 108 项/行为真实理念。

---

> **讨论稿（待确认，2026-12-16）**：`计划-20261216-权限配置与代理架构收敛.md` —— 权限配置文件（全局 `permissions-global.json` + guest `permissions.json` + `PermissionViewPolicy`）、OAID 行为结论（已一致，无需改）、包可见性确认（允许）、删除死代码（`ContentResolverProxy` 657 行 / `IdentitySpoofingEngine` 640 行）、`SystemServiceProxyManager` 3591 行拆分、`GuestCaller` 单源。

## 一、现在做（12-15 晚）

| 序 | 任务 | 层 | 判据 |
| --- | --- | --- | --- |
| 0 | **把骨架接入现有已接线实现**（调查见 `../输出/变更/20261215-探针栈式执行与容器标识接线调查.md` §三） | binder/model | **已实现**（`6eea47f`/`5f0d3b6`/`17d92a2`/`00717b2`，见 `../输出/变更/20261215-容器设备身份实现进度.md`）：① `DeviceIdentifierPolicy` → `TelephonyManagerProxyHandler`（含删假 MEID / 修 networkType）；③ `checkSelfPermission` → `ActivityManagerProxy.checkPermissionForDevice` + PM `checkPermission` 改策略；④ `ANDROID_ID` 改走 `GuestProcessIdentity` 写 `Settings$Secure.sNameValueCache.mValues`；另加 `Build.getSerial` 代理。**剩**：`deviceProfiles`/`registerProcessPid` 调用点、`IPermissionManager.checkPermission` 代理、真机验（待新容器包） |
| 1 | **批次 III Telephony 异常语义对齐**（差距 #1/#2） | binder（SystemServiceProxyManager） | `getImei/getMeid/getDeviceId/getImei(slot)` 与真机同 `SecurityException`（文案含 `does not meet the requirements to access device identifiers`）；`checks.log` 有 `S identity …` |
| 2 | **批次 I/II `ANDROID_ID` derive 接线**（差距 #4） | virtualization/binder | guest `ANDROID_ID` = 该实例派生值（≠宿主、≠其它 guest）；Gaia 一致性 |
| 3 | **权限视图同构**（差距 #5） | binder | guest `checkSelfPermission(READ_PHONE_STATE)` 与宿主一致（或按开关记录） |
| 4 | **`Build.getSerial` / `networkType` / wifi.mac 对齐**（差距 #3/#6/#7） | binder | 与真机同异常类型/报错/返回值 |
| 5 | **包可见性范围确认**（差距 #8） | binder（政策决策） | 定「hostPackages 全可见」是否 intended，写入设计 |
| 6 | **OAID 三方对照已完成 / 差异归因**（差距 #9） | 容器/探针 | 三方 OAID 一致（`e8****b4`）；剩文案方法名前缀、`wifi.mac` 权限语义、`perm.asus`、容器 AAID/`signatures`、Gaia `ANDROID_ID` 复核 → 记录 §5.6 |
| 7 | **WebView MIME / 拆 via 后门**（差距 #10） | Kotlin/WebView | `计划-WebView本地根因-ContextUtils-20261214.md` |
| 8 | **deepseek NPE 复测**（差距 #11） | 真机 | 对齐 #1–#5 后 deepseek 不再 NPE |
| 9 | **S4d `PackageListPolicy`**（差距 #12） | binder | `PackageManagerProxy` ≤ ~250 行；`module-test` 绿 |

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
| `计划-patch损耗优化.md`、`计划-patch完成信号与库级同步.md`、`计划-native-L6-触发与白名单.md` | native patch / 加载监视 |
| `计划-路径规则预解析成表（暂不执行）.md`、`计划-路径冷热优化（暂不执行）.md` | 暂不执行 |
| `计划-设备伪装与网络策略接线（暂不执行）.md` | 暂不执行 |
| `计划-CI并行与耗时优化.md` | CI 并行/耗时 |
| **2026-12-15 归档/废弃的 11 月旧计划**（指针存根已从本目录删除；正文在 `../archive/已完成计划-2026-11/`）：`动态代理转交与AOSP源码获取规范`、`拆分进度与顺序`、`大文件拆包与职责导出`、`接管后下一步…`、`语义等价重构清单`、`ActivityThreadHook与Binder语义重构`、`B4-4剩余批次边界`、`验收与流程` | 不在计划中维护 |
| 旧滚动版 README（2026-12-13） | 归档：`../archive/已完成计划-2026-12/计划-README-20261213-归档.md` |
