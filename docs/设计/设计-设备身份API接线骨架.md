# 设计：设备身份 API 的接线骨架（2026-12-12）

> 触发：deepseek 启动后崩在 APMPlus（`oz6.H0` 读 static 为 null，见
> `../输出/记录/记录-20261212-deepseek启动崩溃采样.md`），头号嫌疑是**设备标识类 API 未接线**。
> 用户要求：**先设计全部架构骨架，再填功能，不要边做边改**；新补的 API 要有调试输出。
> 本文只做设计，**不含代码改动**。

---

## 一、现状盘点：骨架 70% 已有，缺的是"通电"

| 能力 | 现有实现 | 状态 |
| --- | --- | --- |
| **标识生成**（纯函数，由 instanceId 确定性派生） | `IdentitySpoofingEngine.generateConsistentAndroidId/Imei/Imsi/Phone/SimSerial/Mac/Serial` | ✅ **已写好**，无调用者 |
| **ANDROID_ID 的拦截与覆盖** | `ContentResolverProxy.settingsOverrides` + `setSettingsOverride(instanceId, key, value)`（`:109`），查询时读（`:244`） | ⚠️ **读者有、写者无** |
| **Telephony 代理** | `SystemServiceProxyManager:1471-1476` 的 `getDeviceId` / `getImei` / `getSubscriberId` handler | ⚠️ 有 handler，返回值来源待查（很可能恒返回同一常量或 null） |
| **Build.* 静态字段** | `IdentitySpoofingEngine.spoofBuildFields/spoofBuildVersionFields/spoofSerial` | ⚠️ 已写，无调用者 |
| **WiFi MAC / 广告 ID** | `spoofWifi` / `spoofAdvertisingId` | ⚠️ 已写，无调用者 |
| **设备档案**（型号/品牌/SDK/分辨率…） | `DeviceProfile` + `applyDeviceProfile(profile, instanceId)` | ⚠️ 已写，无调用者；`deviceProfiles` 属"设备伪装暂不实现" |
| **引擎本身** | `IdentitySpoofingEngine`（`@Inject`，注在 `VirtualEngine`） | ❌ **零调用**（`现状/README.md` 已标） |

**结论**：不缺"怎么生成"，缺 **"谁在什么时候调、调完写到哪里、怎么验证生效"**。本文设计的就是这条链路。

---

## 二、目标架构（三层 + 一条调试线）

```text
┌─ 第一层：真相源（guest 进程内，进程级单例）──────────────────────┐
│  GuestProcessIdentity                                             │
│    install(instanceId, packageName)   ← 由 bind 期调用，纯派生    │
│    androidId / imei / imsi / iccid / phone / mac / serial         │
│    buildFields: Map<String,String>（型号/品牌/SDK/指纹…）          │
│    source: DERIVED | PROFILE | DEVICE                             │
└───────────────┬───────────────────────────────────────────────────┘
                │ 只读订阅（各适配点自己取，不互相依赖）
┌───────────────▼─ 第二层：API 适配点（都已在 guest 进程内）────────┐
│  ① ContentResolverProxy.setSettingsOverride(instanceId,"android_id")│
│  ② SystemServiceProxyManager 的 Telephony handler（imei/imsi/sim）│
│  ③ Build 静态字段反射写入（只在本进程有效）                        │
│  ④ PackageManagerProxy 的 getPackageInfo(GET_SIGNATURES)（后续）   │
│  ⑤ Wi-Fi Mac / AdvertisingId（后续）                               │
└───────────────┬───────────────────────────────────────────────────┘
                │ 每次取值都记一行
┌───────────────▼─ 第三层：调试输出（复用现有通道）──────────────────┐
│  DiagnosticsHolder.stage("identity", "api=… instance=… value=…")  │
│    → files/checks.log（S identity …），探针/人可 grep             │
│  DebugTrace.detail("identity", …)                                 │
│    → files/debug-trace.log（细节，含调用方进程/线程）              │
└───────────────────────────────────────────────────────────────────┘
```

### 为什么真相源放 guest 进程内（关键决策）

| 方案 | 跨进程成本 | 子进程可用 | 一致性 |
| --- | --- | --- | --- |
| **A. guest 进程内派生（推荐）** | **0**（bind 时已持有 `instanceId`） | ✅ 每个子进程独立 bind，各自 install | 同一 instanceId → 同一值（纯函数） |
| B. 主进程生成 → 写 `identity.json` → guest 读 | 文件 IO + 时序（写在前读在后） | ⚠️ 子进程也要读 | 需要处理"文件缺失/半写" |
| C. intent extra 传 | 只有首次启动 Activity 带 | ❌ 子进程拿不到 | 会话复用后失效 |
| D. guest 进程 Binder 问主进程 | 一次 IPC/取值 | ❌ 子进程要重新解析 | 最重 |

**选 A 的理由**：`GuestApplicationBinder.bindApplication(instanceId, packageName, …)` 在**每个** guest 进程（含子进程）都会跑，
且 `IdentitySpoofingEngine` 的所有生成函数都是 `(instanceId) → String` 的纯函数。
⇒ 既不需要落盘，也不需要 IPC，而且天然满足"同 instance 重启后标识不变"。

**代价**：无法"继承真机某些字段"（如真实型号）。这属于 `DeviceProfile` 路线（B/C 方案 + 设备伪装功能），
**不在本次范围**；本次只做 `source=DERIVED`，`DeviceProfile` 留接口。

---

## 三、数据结构（骨架先定，功能后填）

```kotlin
// 位置建议：core:model（跨模块、纯数据、无 Android 依赖 → 可纯 JVM 测）
enum class IdentitySource { DERIVED, PROFILE, DEVICE }

data class DeviceIdentity(
    val instanceId: String,
    val packageName: String,
    val androidId: String,      // 16 hex
    val imei: String,           // 15 位 + Luhn
    val imsi: String,           // MCC+MNC+MSIN
    val iccid: String,          // 19-20 位
    val phoneNumber: String,
    val macAddress: String,
    val serial: String,
    val buildFields: Map<String, String>,   // MODEL / BRAND / MANUFACTURER / FINGERPRINT / …
    val source: IdentitySource = IdentitySource.DERIVED,
)
```

**生成规则**（沿用 `IdentitySpoofingEngine` 现有实现，不重写）：

| 字段 | 规则 |
| --- | --- |
| `androidId` | `sha256(instanceId + "androidId")` 前 16 hex |
| `imei` | `sha256(instanceId + "imei")` 前 14 位 + Luhn 校验位 |
| `imsi` | MCC(460) + MNC(01) + `sha256` 前 10 位 |
| `macAddress` | `02:` 前缀 + `sha256` 5 字节（本地管理位，避免撞真实设备） |
| `buildFields` | `MODEL`/`BRAND` 等保持**与宿主一致**（改了就更容易被检测） |

> ⚠ 设计取舍：`buildFields` **默认不伪装**。理由：容器目标是"看起来像真机"，宿主本身就是真机；
> 伪造型号反而制造矛盾（例如 Build.MODEL 与 `ro.product.model` 不一致）。只在 `DeviceProfile` 路线才改。

---

## 四、接线点清单（骨架 = 先全部接上并打日志，功能 = 逐个打开开关）

| # | API | 接线位置 | 现在的行为 | 骨架阶段（第一批） | 功能阶段 |
| --- | --- | --- | --- | --- | --- |
| ① | `Settings.Secure.getString(android_id)` | `ContentResolverProxy.setSettingsOverride`（`:109`） | 读者在 `:244`，**无写者** | bind 时写入 + 打日志 | 直接生效（无开关） |
| ② | `TelephonyManager.getDeviceId/getImei/getSubscriberId` | `SystemServiceProxyManager:1471-1476` | handler 存在，取值来源待查 | 改成从 `GuestProcessIdentity` 取 + 打日志 | 开关 `debug.nextvm.identity.telephony` |
| ③ | `Build.MODEL/BRAND/...` | `guestapp/startup` 新增 `BuildFieldSpoofer` 装配件 | 未接线 | 装配件先只**读并打日志**（不改字段） | 开关 `debug.nextvm.identity.build` |
| ④ | `PackageManager.getPackageInfo(GET_SIGNATURES)` | `PackageManagerProxy:194`（已有 legacy fallback） | 有 fallback | 只在日志里标"走了 fallback" | 后续 |
| ⑤ | `WifiManager.getMacAddress` / `AdvertisingIdClient` | 暂无 | — | 留 TODO + 日志占位 | 后续 |

**骨架阶段的意义**：全部接上但**不改变 guest 观察到的值**（除了 ①，因为它的读者本来就在等数据），
这样能先验证"链路是否被调用、调用频率、取值是否合理"，再决定要不要真改值。

---

## 五、调试输出规范（用户要求"新补的 API 建议在某处输出调试"）

### 5.1 通道选择

| 通道 | 内容 | 为什么用它 |
| --- | --- | --- |
| `DiagnosticsHolder.stage("identity", msg)` | 每次**取值**一行：`api=… instance=… value=…` | 落到 `files/checks.log`，探针/人可直接 grep；不受 ROM 吞日志影响 |
| `DebugTrace.detail("identity", msg)` | 首次 install、异常、开关状态 | 落到 `files/debug-trace.log`，含进程/线程上下文 |

**不用 `GuestBreadcrumb`**：它参与 golden 契约（C1–C12 按行首前缀断言），写进去会污染契约。

### 5.2 格式（固定 key=value，与 `CmdReceiver` / breadcrumb 风格一致）

```text
S identity install instance=com.deepseek.chat_1797… pkg=com.deepseek.chat src=DERIVED androidId=3f2a…c1 imei=8612…9
S identity api=s3-android-id instance=… value=3f2a…c1 reader=ContentResolverProxy
S identity api=s1-telephony.getDeviceId instance=… value=8612…9 slot=0
S identity skip reason=flag-off flag=debug.nextvm.identity.build
S identity fail api=… instance=… error=<类型>: <message>
```

### 5.3 脱敏（重要）

IMEI / IMSI / MAC 属敏感值。规则：

- `checks.log` 只写 **前 4 + 后 2 位**（`8612…9`）
- 完整值只在 `debug.nextvm.identity.verbose=1` 时写进 `debug-trace.log`
- 绝不写进 `logcat`（vivo 会吞，且更容易泄漏）

### 5.4 查询方式（下一轮采样直接用）

```powershell
adb -s 10AFA8169Z0039G shell "run-as com.nextvm.app cat files/checks.log" | Select-String 'identity'
```

---

## 六、开关（每个 API 一个，默认值需讨论）

| 开关 | 默认 | 作用 |
| --- | --- | --- |
| `debug.nextvm.identity` | **1**（开） | 总开关：关掉则所有 identity 适配点退化为原行为 |
| `debug.nextvm.identity.androidId` | 1 | ① Settings.Secure 覆盖 |
| `debug.nextvm.identity.telephony` | **0**（先关） | ② IMEI/IMSI 替换；关闭时只打日志不改值 |
| `debug.nextvm.identity.build` | **0**（先关） | ③ Build 字段替换 |
| `debug.nextvm.identity.verbose` | 0 | 写完整值（仅 debug-trace） |

> 默认值理由：① 风险最低（只是给一个 key 填值，guest 本来就该看到稳定 ID）；
> ②③ 会改变 guest 观察到的设备指纹，可能触发新的检测/兼容问题 → **先只观测后启用**。

---

## 七、实现顺序（骨架 → 通电，严格分批）

### 批次 I：骨架（不含行为变化）

1. `core:model` 新增 `DeviceIdentity` + `IdentitySource`（纯数据）
2. `core:model` 新增 `DeviceIdentityDeriver`（纯函数，把 `IdentitySpoofingEngine` 里的生成逻辑**搬**过来并加单测）
3. `core:virtualization` 新增 `GuestProcessIdentity`（进程级单例：`install(instanceId, packageName)` + `current(): DeviceIdentity?`）
4. `GuestApplicationBinder.bindApplication` 开头调用 `GuestProcessIdentity.install(...)`（1 行）+ 打 `S identity install …`
5. 单测：`DeviceIdentityDeriverTest`（同 instanceId 稳定、不同 instanceId 不同、IMEI Luhn 有效、MAC 本地管理位）

**判据**：`checks.log` 出现 `S identity install …`，且 guest 行为完全不变（golden 12/12、`applied=3 slots=29` 不变）。

### 批次 II：接通 ①（android_id）

1. `GuestApplicationBinder` 在 `registerGuestRedirections` 之后调
   `contentResolverProxy.setSettingsOverride(instanceId, "android_id", identity.androidId)`
2. 打日志 `S identity api=s3-android-id …`
3. 探针新增一项（可选）：guest 侧 `Settings.Secure.getString(resolver,"android_id")` 与 install 日志一致

**判据**：`checks.log` 出现 write 行；探针读到的值与写的一致；deepseek 崩溃是否消失（这是本次采样的核心验证）。

### 批次 III：② Telephony（默认关，只观测）

1. handler 改成从 `GuestProcessIdentity` 取；开关关闭时**返回原值 + 打日志**
2. 观察 deepseek 是否还有其它异常

### 批次 IV：③ Build 字段（默认关）

1. 新增 `guestapp/startup/BuildFieldSpoofer`（装配件，遵循现有 startup/ 的形态）
2. 默认关闭，只读并打日志

### 批次 V：④⑤ 签名 / MAC / AAID（后续，按需）

---

## 八、需要你决定的问题

| # | 问题 | 我的建议 |
| --- | --- | --- |
| **1** | 真相源用 **guest 进程内纯派生**（A），还是要**落盘 `identity.json`**（B，为将来"继承真机/自定义档案"留位置）？ | **先 A**。A 零 IO、零 IPC、天然一致；B 的收益（自定义档案）属设备伪装功能，等那批再做 |
| **2** | `buildFields` 默认**不伪装**（与宿主一致），对吗？ | 对。容器目标是"像真机"，宿主就是真机；伪造型号反而制造矛盾 |
| **3** | `telephony` / `build` 两个开关默认 **0**（只观测）？还是直接 1？ | **默认 0**。先拿日志证明"链路被调用且取值合理"，再开。否则 deepseek 的行为变化会与 identity 改动混在一起，分不清归因 |
| **4** | `IdentitySpoofingEngine`（805 行，零调用）**保留还是拆**？ | **拆**：把纯生成函数搬到 `core:model` 的 `DeviceIdentityDeriver`（可测），引擎只剩"反射写字段"的执行层；它现在的 40+ 处 spoof 逻辑大半属设备伪装（暂不实现），可先只留 Build/ANDROID_ID 两条 |
| **5** | 调试日志的 `value` 是否要脱敏（前 4 + 后 2）？ | **要**。IMEI/IMSI 落到文件里也是泄漏面；完整值只在 verbose 开关下进 debug-trace |

---

## 九、与 deepseek 崩溃的关系（先把话说清）

本次崩溃**不能证明**是设备标识缺失导致。批次 II 完成后的判据是**判别实验**：

| 结果 | 结论 |
| --- | --- |
| 接上 android_id 后 deepseek 不再崩 | 根因就是标识缺失 → 继续批次 III/IV |
| 仍然崩在同一处 | 标识不是原因 → 回到 `oz6.H0` 反查（baksmali / 与另一个容器对照） |

所以批次 I 的价值不只是"补 API"，而是**让这个判别实验成为可能**（没有 `GuestProcessIdentity`，就没有统一取值口径可比）。
