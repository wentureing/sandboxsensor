# 设计：设备身份 API 的接线骨架（2026-12-12，v2）

> 触发：deepseek 启动后崩在 APMPlus（`oz6.H0` 读 static 为 null，见
> `../输出/记录/记录-20261212-deepseek启动崩溃采样.md`），头号嫌疑是**设备标识类 API 未接线**。
> 用户要求：**先设计全部架构骨架，再填功能，不要边做边改**；新补的 API 要有调试输出。
> 本文只做设计，**不含代码改动**。

## 修订记录

| 版本 | 变更 | 原因 |
| --- | --- | --- |
| v1 | 真相源 = **guest 进程内纯派生**（`sha256(instanceId)`） | 零 IO、零 IPC、天生一致 |
| **v2（本文）** | 真相源 = **宿主基底 + 落盘 `identity.json` + 可人工编辑**；纯派生降级为"文件缺失时兜底" | v1 的派生值**与真机无关**：`Build.MODEL` 派生不出合理型号；`android_id` 必与真机不同（某些 SDK 判"设备变更"）；**且无法人工调整**（用户要求可改文件） |

---

## 一、现状盘点：骨架 70% 已有，缺的是"通电"，且有两处实据缺陷

| 能力 | 现有实现 | 状态 |
| --- | --- | --- |
| 标识生成（纯函数） | `IdentitySpoofingEngine.generateConsistentAndroidId/Imei/Imsi/Mac/Serial` | ✅ 已写好，无调用者 |
| ANDROID_ID 覆盖 | `ContentResolverProxy.settingsOverrides` + `setSettingsOverride`（`:109`），查询时读（`:244`） | ⚠️ **读者有、写者无** |
| Telephony 代理 | `SystemServiceProxyManager:1471-1476` | ⚠️ 见下方两处缺陷 |
| Build 字段 | `spoofBuildFields/spoofBuildVersionFields/spoofSerial` | ⚠️ 已写，无调用者 |
| 设备档案 | `DeviceProfile` + `applyDeviceProfile` | ⚠️ 属"设备伪装暂不实现" |
| 引擎本身 | `IdentitySpoofingEngine`（805 行） | ❌ **零调用** |

### 实测到的两处缺陷（`SystemServiceProxyManager`）

```kotlin
// ① IMEI：getDeviceProfileForPid 依赖 pidToInstance（已知空表）→ 恒 null → 落到原始系统调用
private fun handleGetImei(...): Any? {
    val profile = manager.getDeviceProfileForPid(Process.myPid())
    return profile?.imei?.ifEmpty { generateFakeImei() } ?: invokeOriginalOf(original, method, args)
}

// ② IMSI：硬编码美国 T-Mobile，且所有 guest 同一个 MSIN
val mcc = profile?.mcc ?: "310"; val mnc = profile?.mnc ?: "260"
return "${mcc}${mnc}${generateConsistentDigits(profile?.serial ?: "default", 10)}"
```

| 缺陷 | 后果 |
| --- | --- |
| IMEI 回落到真机（Android 10+ = null 或 SecurityException） | 行为"意外地正确"，但**不可控**（取决于宿主权限） |
| IMSI = `310260` + `"default"` 派生 | ① 美国运营商配中国机型 = 矛盾；② **所有 guest IMSI 相同** → 多开一眼关联 |

---

## 二、目标架构（三层 + 一条调试线）

```text
┌─ 生成（主进程，一次性/按需）─────────────────────────────────────┐
│  CmdReceiver: IDENTITY_GEN / IDENTITY_SET / IDENTITY_SHOW          │
│    读宿主：Build.MODEL/BRAND/MANUFACTURER/DEVICE/HARDWARE/         │
│            FINGERPRINT/SDK_INT、Settings.Secure.ANDROID_ID、       │
│            TelephonyManager（能读到就记，读不到记 null）、          │
│            用户通过 --es imei 手工注入的真值                        │
│    → 逐字段决定 inherit | derive-tac | derive | null               │
│    → 写 <container>/files/virtual/data/<instance>/identity.json    │
│    → 日志 S identity gen instance=… inherited=[…] derived=[…] null=[…]│
└───────────────┬────────────────────────────────────────────────────┘
                │ 文件（唯一跨进程通道；可人工编辑）
┌───────────────▼─ 真相源（guest 进程内，进程级单例）──────────────┐
│  GuestProcessIdentity.install(instanceId)                          │
│    读 identity.json（guest 的 dataDir 就是该目录）                  │
│    缺失/损坏 → 纯派生兜底 + S identity fallback reason=…            │
│    暴露只读 DeviceIdentity                                         │
└───────────────┬────────────────────────────────────────────────────┘
                │ 各适配点自取，互不依赖
┌───────────────▼─ 适配点（都在 guest 进程内）──────────────────────┐
│  ① ContentResolverProxy.setSettingsOverride(instanceId,"android_id")│
│  ② Telephony handler（imei/imsi/iccid/phone，按 targetSdk 决定可见性）│
│  ③ Build 静态字段（只在本进程有效）                                 │
│  ④ PackageManager getPackageInfo(GET_SIGNATURES)（后续）            │
│  ⑤ Wi-Fi MAC / AdvertisingId（后续）                                │
└───────────────┬────────────────────────────────────────────────────┘
                │ 每次取值记一行
┌───────────────▼─ 调试输出（复用现有通道）──────────────────────────┐
│  DiagnosticsHolder.stage("identity", "api=… instance=… value=…")   │
│    → files/checks.log（S identity …）                              │
│  DebugTrace.detail("identity", …) → files/debug-trace.log          │
└────────────────────────────────────────────────────────────────────┘
```

**为什么必须落盘**（v1 的纯派生被替换的原因）：

| # | 用途 |
| --- | --- |
| ① | **跨进程传递**：宿主信息只能在主进程读，适配点在 guest 进程（deepseek 有 4 个进程） |
| ② | **可人工修改**（用户要求）：`run-as` 改文件即改 guest 看到的身份，不用重编译 |
| ③ | **可审计**：排查时直接看"这个 guest 认为自己是哪台设备" |
| ④ | **一次生成多次使用**：4 个进程各读一次，不必各自读宿主 |
| ⑤ | **探针对照**：guest 侧真值 vs 文件值，一比就知道哪个 API 没接上 |

---

## 三、字段策略（核心设计）

### 3.1 能继承就继承，拿不到才派生

| 字段 | 默认来源 | 可选 | 说明 |
| --- | --- | --- | --- |
| `model` / `brand` / `manufacturer` / `device` / `hardware` / `sdkInt` | **inherit（宿主）** | — | 宿主是真机；编造只会与 `ro.product.*` 自相矛盾 |
| `fingerprint` | **inherit** | 可微调 `incremental` | 同上 |
| `androidId` | **derive**（`sha256(instanceId)` 16 hex） | **host** | 真机 ANDROID_ID 本就按 app 签名作用域不同 → derive **更接近真机行为**；`host` 留给"必须与真机一致"的检测场景 |
| `imei` | **inherit**（用户提供 / 容器能读到时） | `derive-tac`、`derive`、`null` | 见 §3.2 |
| `imsi` | **inherit MCC/MNC + derive MSIN** | — | 现状硬编码 `310/260` 必须改 |
| `iccid` / `phoneNumber` | derive | — | 宿主基本读不到 |
| `macAddress` | derive（`02:` 本地管理位） | host | Android 6+ 宿主读到的是 `02:00:00:00:00:00` |
| `serial` | derive（若宿主可读则 inherit） | — | Android 10+ 宿主读不到 |

### 3.2 IMEI 的三档模式（讨论结论）

> **伪装的目的不是"给个非空值"，而是"让 guest 看到的世界与它所认为的那台设备自洽"。**

| 规则 | 内容 | 理由 |
| --- | --- | --- |
| **R1 API 可见性优先** | guest `targetSdk >= 29` 且无特权时，真机上 `getImei()` 本来就返回 **null 或抛 SecurityException** → 容器应**同样**返回 null/抛（`mode=null`） | 编值会造出"本不该有值的设备有值"这一**新增异常信号**，比返回 null 更危险 |
| **R2 TAC 一致性** | 一旦给值，**前 8 位必须继承宿主 TAC**（机型段），只改序列号 + 重算 Luhn | 指纹 SDK 会查 TAC 库；随机 TAC 与 `Build.MODEL` 不符 = 直接穿帮 |
| **R3 MCC/MNC 一致性** | IMSI 的 MCC/MNC 继承宿主（或配置），MSIN 按 instanceId 派生 | 现状 `310/260` 配中国机型矛盾；`"default"` 让所有 guest IMSI 相同 |

| 模式 | IMEI 取值 | 什么时候用 |
| --- | --- | --- |
| **`inherit`（默认）** | 宿主真值（用户 `--es imei` 提供或容器可读） | 单实例；零穿帮面 |
| **`derive-tac`** | 宿主 TAC（前 8）+ 派生序列号（6）+ Luhn（1） | **多实例并行**：每个 guest 不同，但机型自洽 |
| **`derive`** | 完全派生 | 拿不到宿主 TAC 时的最后手段（有穿帮风险） |
| **`null`** | 返回 null / 抛 SecurityException | guest targetSdk ≥ 29（与真机一致） |

**"如果 SDK 不校验，还要不要伪装"**：不校验时伪装成本≈0、收益=多开去关联；
但只跑一个实例且读得到真值时，**继承真值风险最低**。所以由"并发实例数 + targetSdk"决定，不拍脑袋。

---

## 四、`identity.json` 结构与存放

```jsonc
{
  "schema": 1,
  "instanceId": "com.deepseek.chat_1797085232912",
  "packageName": "com.deepseek.chat",
  "generatedAt": "2026-12-12T23:40:00+08:00",
  "generatedFrom": "host",              // host | manual | fallback
  "fields": {
    "model":   { "value": "V2463A", "source": "inherit" },
    "brand":   { "value": "vivo",   "source": "inherit" },
    "sdkInt":  { "value": "35",     "source": "inherit" },
    "androidId": { "value": "3f2a…c1", "source": "derive" },
    "imei":    { "value": "8612…9", "source": "inherit" },
    "imeiMode": { "value": "inherit", "source": "config" },
    "imsi":    { "value": "46000…", "source": "inherit-mcc+derive-msin" },
    "macAddress": { "value": "02:…", "source": "derive" }
  }
}
```

- 路径：`/data/user/0/com.nextvm.app/files/virtual/data/<instance>/identity.json`
  （= guest 的 `dataDir`，guest 进程可直接读；`run-as` 可改）
- **写时机**：`IDENTITY_GEN`（显式）+ 安装时自动生成一次（保证 guest 首次启动就有文件）
- **读时机**：每次 guest 进程 bind（含子进程）；读失败 → 纯派生兜底 + 日志
- **改完要 STOP + LAUNCH**：避免半写/缓存不一致（与 `path_spoof.conf` 的"改完需重启"一致）

---

## 五、命令设计（"暂时用命令生成真相文件"）

沿用现有 `am broadcast -n com.nextvm.app/.CmdReceiver -a com.nextvm.cmd.<NAME>` 风格：

| 命令 | 参数 | 行为 | 输出 |
| --- | --- | --- | --- |
| **`IDENTITY_GEN`** | `--es instance <id>`；`--es imei <真值>`（可选，你提供）；`--es androidIdMode derive\|host`；`--es force 1` | 读宿主 + 合并入参 → 写文件 | `S identity gen instance=… inherited=[…] derived=[…] null=[…]` |
| **`IDENTITY_SHOW`** | `--es instance <id>` | 打印文件字段 + 解析结果（脱敏） | `S identity show …` + 每字段一行 |
| **`IDENTITY_SET`** | `--es instance <id> --es key <k> --es value <v>` | 单字段改（写回文件，`source=manual`） | `S identity set key=… old=… new=…` |
| （可选）`IDENTITY_APPLY` | `--es instance <id>` | STOP + LAUNCH 一条命令完成 | — |

**为什么提供 `IDENTITY_SET` 而不只让手改 JSON**：手改 JSON 容易漏逗号/写错类型，`SET` 能校验并回写。

---

## 六、调试输出规范

### 6.1 通道

| 通道 | 内容 | 理由 |
| --- | --- | --- |
| `DiagnosticsHolder.stage("identity", msg)` | 生成 / 每次取值 / 开关跳过 | 落 `files/checks.log`，探针与人可直接 grep；不受 ROM 吞日志影响 |
| `DebugTrace.detail("identity", msg)` | 首次 install、异常、verbose 完整值 | 落 `files/debug-trace.log` |

**不用 `GuestBreadcrumb`**：它参与 golden 契约（C1–C12 行首前缀断言），写入会污染契约。

### 6.2 格式（固定 key=value）

```text
S identity gen instance=… src=host inherited=[model,brand,sdk] derived=[androidId,mac] null=[imei]
S identity install instance=… pkg=com.deepseek.chat src=file androidId=3f2a…c1
S identity api=s3-android-id instance=… value=3f2a…c1 reader=ContentResolverProxy
S identity api=s1-telephony.getImei instance=… value=8612…9 mode=inherit targetSdk=35 granted=false
S identity skip api=… reason=flag-off flag=debug.nextvm.identity.telephony
S identity fail api=… error=<类型>: <message>
S identity fallback instance=… reason=no-file
```

### 6.3 脱敏（已确认）

- `checks.log`：只写**前 4 + 后 2**（`8612…9`）
- 完整值：仅 `debug.nextvm.identity.verbose=1` 时进 `debug-trace.log`
- 绝不写 logcat

### 6.4 查询

```powershell
adb -s 10AFA8169Z0039G shell "run-as com.nextvm.app cat files/checks.log" | Select-String 'identity'
```

---

## 七、开关（默认值已确认）

| 开关 | 默认 | 作用 |
| --- | --- | --- |
| `debug.nextvm.identity` | **1** | 总开关 |
| `debug.nextvm.identity.androidId` | 1 | ① Settings.Secure 覆盖（derive 默认，`androidIdMode` 可切 host） |
| `debug.nextvm.identity.telephony` | **0** | ② IMEI/IMSI；关闭时**只打日志不改值** |
| `debug.nextvm.identity.build` | **0** | ③ Build 字段替换 |
| `debug.nextvm.identity.verbose` | 0 | 写完整值（仅 debug-trace） |

---

## 八、实现顺序（先骨架，后通电；严格分批）

### 批次 I：骨架（**零行为变化**）

1. `core:model` 新增 `DeviceIdentity` + `IdentitySource`（纯数据）
2. `core:model` 新增 `DeviceIdentityDeriver`（把 `IdentitySpoofingEngine` 的纯生成逻辑**搬**过来）+ 单测
3. `core:model` 新增 `IdentityFile`（`identity.json` 的读写 + schema 校验，纯 JVM 可测）
4. `core:virtualization` 新增 `GuestProcessIdentity`（进程级单例：`install(instanceId)` → 读文件 / 兜底派生）
5. `GuestApplicationBinder.bindApplication` 开头 `GuestProcessIdentity.install(instanceId)`（1 行）+ `S identity install …`
6. `CmdReceiver` 新增 3 个命令（`IDENTITY_GEN/SHOW/SET`）

**判据**：`checks.log` 出现 `S identity install …`；**guest 行为不变**（golden 12/12、`applied=3 slots=29` 不变）。

### 批次 II：接通 ①（android_id，默认开）

1. `GuestApplicationBinder` 调 `setSettingsOverride(instanceId, "android_id", identity.androidId)`
2. 日志 + 探针核对（guest 读到的值 = 文件里的值）

**判据**：探针值与文件一致；**deepseek 是否还崩**（判别实验，见 §十）。

### 批次 III：② Telephony（默认**关**，只观测）

1. handler 改成从 `GuestProcessIdentity` 取值；**同时按 R1 处理 targetSdk**
2. 顺手修掉 `310/260` 硬编码（改继承宿主 MCC/MNC）
3. 开关关闭时**返回原值 + 打日志**（先证明链路被调用）

### 批次 IV：③ Build 字段（默认**关**）

1. 新增 `guestapp/startup/BuildFieldSpoofer`（沿用现有 startup/ 形态）
2. 默认只读并打日志

### 批次 V：④⑤ 签名 / MAC / AAID（后续）

---

## 九、待确认（更新）

| # | 问题 | 状态 |
| --- | --- | --- |
| 1 | 真相源：纯派生 vs 宿主基底+落盘 | ✅ **已定 v2：宿主基底 + 落盘 + 可编辑**；纯派生只作兜底 |
| 2 | `buildFields` 默认不伪装 | ✅ 已定：默认 inherit（与宿主一致） |
| 3 | `telephony` / `build` 开关默认 0 | ✅ 已定 |
| 4 | `IdentitySpoofingEngine`（805 行）拆还是留 | ⏳ **待定**：建议拆成 `core:model` 的纯 deriver + 执行层 |
| 5 | IMEI/IMSI 脱敏 | ✅ 已定：前 4 + 后 2 |
| 6 | `androidId` 默认模式 | ✅ 已定：**derive 默认，允许 host** |
| 7 | **IMEI 默认模式** | ⏳ **待定**：`inherit`（单实例）/ `derive-tac`（多实例）/ `null`（targetSdk≥29）；建议默认按 R1 自动切换 |

---

## 十、与 deepseek 崩溃的关系

本次崩溃**不能证明**是设备标识缺失导致。批次 II 之后的判据是**判别实验**：

| 结果 | 结论 |
| --- | --- |
| 接上 android_id 后 deepseek 不再崩 | 根因是标识缺失 → 继续批次 III/IV |
| 仍崩在同一处 | 标识不是原因 → 回 `oz6.H0` 反查（baksmali / 与另一个容器对照） |

批次 I 的价值不只是"补 API"，而是让这个判别实验成为可能（没有统一取值口径，就没有可对照的变量）。
