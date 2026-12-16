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

### 3.2 IMEI：**默认不伪装**（2026-12-12 查规范后修正）

#### 规范（[ETSI TS 123 003 §6.2.1](https://www.etsi.org/deliver/etsi_ts/123000_123099/123003/16.11.00_60/ts_123003v161100p.pdf)、3GPP TS 23.003）

```text
IMEI(15) = TAC(8) + SNR(6) + 校验位(1, Luhn)
TAC = Type Allocation Code，前 2 位是 RBI（Reporting Body Identifier）
（2004 年前是 TAC(6) + FAC(2)；现在 FAC 并入 TAC，所以取前 8 位）
```

- 校验位算法：ETSI 附录 A（Luhn），**容器里已有 `luhnCheckDigit`**
- TAC 与机型绑定：可用 TAC 库反查品牌/型号（见 3.2.3）

#### 关键限制：Android 10+ 对**所有 app** 关闭了设备标识

[AOSP「Immutable device IDs」](https://source.android.google.cn/docs/core/permissions/immutable-device-ids) 与
[「Device identifiers」](https://source.android.com/docs/core/connect/device-identifiers) 明确：

| 事实 | 原文/含义 |
| --- | --- |
| 受保护对象 | `IMEI`/`MEID`、`IMSI`、SIM、build serial → 全部改由 **`READ_PRIVILEGED_PHONE_STATE`** 保护 |
| 能访问者 | 仅**平台签名 app**、**特权系统 app**（以及设备/配置所有者、carrier privileges） |
| **与 targetSdk 无关** | 「Device IDs are restricted on **all Android 10 devices**, even if apps **target Android 9 or lower**」 |
| 普通 app 的表现 | 调 `getImei()` 等 → **抛 `SecurityException`**（或返回 null） |

⇒ **目标设备是 Android 15，所以 guest 里任何普通 app「拿不到 IMEI」就是真机行为。**

#### 由此推翻我上一版的建议（v2 §3.2 的 `inherit` 默认）

> **伪装 IMEI 会让容器"比真机更能拿到值" —— 这本身就是最强的虚拟化信号。**

所以四档模式改为：

| 模式 | 取值 | 何时用 |
| --- | --- | --- |
| **`null`（默认）** | 返回 null / 抛 `SecurityException`（按方法语义） | **Android 10+ 全部场景** —— 与真机一致 |
| `inherit` | 宿主真值（需特权；容器作为普通 app 也拿不到） | 只在容器**确实**能读到真值时（例如你把值手工写进 `identity.json`）才有意义 |
| `derive-tac` | TAC(8, 来自机型库或宿主) + 派生 SNR(6) + Luhn(1) | 只有**伪装成 Android 9 及以下**的设备时才有意义（那还要同时改 `Build.VERSION.SDK_INT`，风险大） |
| `derive` | 全派生 | 同上，最后手段 |

**结论**：当前阶段 `telephony` 的目标不是"给值"，而是**"保证与真机一样拿不到"**：
- 现状 `handleGetImei` 的 `?: invokeOriginalOf(...)` 在 Android 10+ 会让原始调用抛 `SecurityException` —— **行为恰好正确**，但**不可控**（依赖宿主权限）
- 改造后应显式返回 null / 抛同样的异常，并记一行日志（`mode=null reason=api29-lock`）

#### 3.2.3 TAC 库（若将来真要 `derive-tac`）

| 来源 | 获取方式 | 说明 |
| --- | --- | --- |
| **GSMA TAD**（官方） | 仅 GSMA 成员/授权组织 | 30 万+ TAC，每日更新 |
| **HiCellTek API** | REST `https://imei.hicelltek.com/api`（`/v1/tac/lookup`、`/v1/tac/batch`）；有现成 Python 客户端 [`hicelltek-tac`](https://pypi.org/project/hicelltek-tac/1.0.0/) | 免依赖客户端，可查 brand/model/chipset |
| 开源 TAC CSV | GitHub 上多个 TAC 数据库导出（离线 csv） | 免费、可离线；时效性略差 |

用途：从 `Build.MODEL` 反查 TAC → 构造"机型自洽"的 IMEI（仅 `derive-tac` 模式需要）。
**注意**：这条路的前提是"要伪装成老设备"，而当前不打算改 `SDK_INT`，所以**暂不引入**。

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

### 批次 III：② Telephony（默认 **`null` 模式**，只保证"与真机一致"）

1. handler 显式返回 null / 抛 `SecurityException`（按方法语义），并记 `mode=null reason=api29-lock`
2. 顺手修掉 `310/260` 硬编码（保留，但只在 `mode!=null` 时生效）
3. 开关关闭时**返回原值 + 打日志**（先证明链路被调用）

**判据**：guest 侧 `getImei()` 的表现与真机一致（探针 `ProbeIdentityActivity` 的 `before-grant` 结果可直接对照）。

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
| 7 | **IMEI 默认模式** | ✅ **已定（查规范后修正）：默认 `null`** —— Android 10+ 对所有 app（含 targetSdk<29）都限制设备标识，伪装 IMEI 会让容器"比真机更能拿到值"，这本身是最强的虚拟化信号（[AOSP immutable device IDs](https://source.android.google.cn/docs/core/permissions/immutable-device-ids)） |
| 8 | 是否引入 TAC 库（GSMA TAD / HiCellTek / 开源 csv） | ⏳ **暂不引入**：只有"伪装成 Android 9 及以下"才需要 TAC 构造，而当前不改 `SDK_INT` |

---

## 十、与 deepseek 崩溃的关系

本次崩溃**不能证明**是设备标识缺失导致。批次 II 之后的判据是**判别实验**：

| 结果 | 结论 |
| --- | --- |
| 接上 android_id 后 deepseek 不再崩 | 根因是标识缺失 → 继续批次 III/IV |
| 仍崩在同一处 | 标识不是原因 → 回 `oz6.H0` 反查（baksmali / 与另一个容器对照） |

批次 I 的价值不只是"补 API"，而是让这个判别实验成为可能（没有统一取值口径，就没有可对照的变量）。

---

## 十一、执行状态（2026-12-13，含 AOSP 核实与真机实测）

> 本节吸收了原 `设计-Java层5个小调整-20261213.md` 的结论（该文档已归档到 `../archive/已并入-20261213/`）。
> 执行顺序与判据见 §八；本节只记**已经验证过的结果**与**被 AOSP/实测改掉的判断**。

### 11.1 五项的状态

| # | 项 | 状态 | 实测/依据 |
| --- | --- | --- | --- |
| **A1** | `targetSdkVersion` 返回 0 | ✅ **已修并验证**（`ad79f66`） | 容器内 `pm.getPackageInfo#1.target=35`、`pm.getTargetSdkVersion=35`（原 0） |
| **A3** | `getPackagesForUid(myUid)` 返回宿主包 | ✅ **已修并验证**（`ad79f66`） | 容器内 `proc.uidPackages=[com.sandbox.probe]`（原 `[com.nextvm.app]`） |
| **A2** | 权限判定矛盾 | ⏸ **降级**（Gaia 同样 `checkSelf=-1 / pm.check=0`） | 见 §11.2 |
| **A4** | `dataDir.exists=false` | ⚠️ **根因已定位，未修** | 见 §11.3 |
| **A5** | `getOpPackageName()` 返回容器包 | ❌ **确认不改** | Gaia 也返回容器包名 → 共性；改它可能让 AppOps 大面积拒绝 |

### 11.2 AOSP 核实改掉了两处判断（教训）

抓了 Android 15 源码（`_ref/aosp/src/ContextImpl.java` 3 802 行、`ApplicationPackageManager.java` 4 169 行）：

| AOSP 事实 | 影响 |
| --- | --- |
| `getOpPackageName()` = `mAttributionSource.getPackageName()` | 只 override 会造成"返回值是 guest、`AttributionSource` 仍是宿主"的内部不一致 |
| **`pm.checkPermission` 走 `getSystemService(PermissionManager.class)` → `IPermissionManager`**（Android 14+ 新服务），**我们没代理** | F4 的根因是"少代理一个服务"；而 `handleCheckPermission` 里那段 auto-grant **对这条 API 是死代码** |
| `getPackagesForUid` 只是 `mPM.getPackagesForUid` 的薄封装 | A3 只需在已有 `IPackageManager` 代理加 uid 分支 |
| `getTargetSdkVersion(pkg)` 是**独立通道**（返回 `-1` 时框架抛 `NameNotFoundException`） | A1 要覆盖两条通道 |

**教训（已写进 AGENTS 规则 25）**：不查 AOSP 就会把中型活当小型活做 —— A2 从"改一个 if 分支"变成"新增一个服务代理"。

### 11.3 A4 的根因：两个判定函数不一致 + v147 的 MIME trade-off

| 方法 | 判定函数 | 结果 |
| --- | --- | --- |
| `getFilesDir()` | `shouldUseSyntheticContent(pathFidelity, contentPathsUseReal=false)` | → **真路径**（`exists=true`） |
| `getDataDir()` | `shouldUseSyntheticMetadata(pathFidelity, detachedAppInfoEnabled())` | → **合成路径**（`exists=false`） |

**而 `getDataDir()` 返回合成是刻意的**（`VirtualContext.kt` L268-274 注释）：

> v147：**这是 MIME 问题的关键点**。WebView 判断 `file://` 是否落在自己数据目录内用的是 `getDataDir()`。
> 返回沙箱 `appDir` 时 → 「文件在 dataDir 内」→ 走特殊分支 → **`text/plain`**。

⇒ **不能简单改成真路径**（会让 WebView MIME 问题回归）。正确方向：保持合成路径，让 native 把
`/data/user/0/<guest>` 的 `stat` 翻译到真实沙箱根。`pattern_is_root_form`（`core/path_pattern.cpp:35`）理论上支持
"带斜杠规则匹配无斜杠查询"，但实测 `exists=false` ⇒ 翻译链没覆盖 `stat`，**待查**。

### 11.4 与 Gaia 的对照（决定"该不该修"的依据）

| 项 | 我们（`ad79f66`） | Gaia | 结论 |
| --- | --- | --- | --- |
| `pm.getPackageInfo.target` | **35** ✅ | 35 | A1 修对了 |
| `proc.uidPackages` | **`[com.sandbox.probe]`** ✅ | 同 | A3 修对了 |
| `ctx.opPackageName` | `com.nextvm.app` | `com.app.hider.master.pro.cn` | **共性 → 不改** |
| `perm.pmCheckSelf` / `checkSelf` | `0` / `-1` | `0` / `-1` | **共性 → A2 降级** |
| `file.selfDataDir.exists` | **false** | **true** | **A4 是真差距** |
| `dev.androidId` | 同宿主 | **独立 `57ba5cd4…`** | **U4 应接线** |
| `dev.maxMemory` | **512MB** | 256MB（同真机） | F6 我们独有 |

> 完整 20 项对照见 `../输出/记录/记录-20261213-Java层能力容器内外对比.md` §六。

### 11.5 2026-12-15 三方对照后的执行状态（宿主 / 容器 / Gaia，探针 `272fd0f`）

> 数据：`../输出/记录/记录-20261215-三方设备指纹对照-宿主容器Gaia.md`。理念依据：`设计-项目设计理念.md` 理念 4「行为真实」。

| 项 | 真机 | Gaia | 容器（当前） | 计划批次 |
| --- | --- | --- | --- | --- |
| `ANDROID_ID` | `91…0d` | **本次 `91…0d`（=宿主；12-13/14 曾为 `57…17`）** | `48ca717`：`b8****76`（派生 ✅） | 已实现（`GuestProcessIdentity.applyAndroidId` + provider 代理） |
| `getImei/getDeviceId/getImei(slot)` | SecurityException | SecurityException | **null** | 批次 III（未做） |
| `getMeid` | SecurityException | SecurityException | **返回值** | 批次 III（未做） |
| `Build.getSerial()` | SecurityException | SecurityException | **IllegalArgumentException(callingPackage/uid)** | 待补 |
| `getSubscriberId/getSimSerialNumber` | SecurityException | SecurityException | SecurityException（同型） | ✅ 同型 |
| 运行时权限 `READ_PHONE_STATE/NUMBERS` | granted | granted | **denied** | 待补 |
| `networkType` | 20 | 20 | **13** | 待补 |
| `WifiInfo.getMacAddress()` | SecurityException（无权限） | 返回 02:00… | 返回 02:00… | 按权限语义对齐 |
| 厂商 OAID 通道 | 旧探针裸 Intent bind 被拒（**调用不对**）；正确入口 `query content://com.vivo.vms.IdProvider/IdentifierId/OAID`；`e5f7480`：宿主 `len64:e8****b4` | `len64:e8****b4` | `48ca717`：`len64:e8****b4`（=宿主） | 结论：vivo OAID 三家一致且透传即真机行为；剩 AAID 容器差异 / `signatures=(none)` / 文案方法名前缀 / `wifi.mac` / `perm.asus`（三方对照记录 §5.6） |
| 包可见性 | 探针全 NameNotFound | webview/via 可见 | **三者皆可见**（hostPackages 全可见） | 范围待确认 |

**现有实现是否已接线（2026-12-15 晚调查，详见 `../输出/变更/20261215-探针栈式执行与容器标识接线调查.md` §三）**：

| 能力 | 原实现接线状态 | 骨架 vs 原实现 |
| --- | --- | --- |
| Telephony 代理 | **已接线**（`installAllProxies` → `installTelephonyProxy`，`TelephonyManagerProxyHandler`） | 原位置更好；把 `DeviceIdentifierPolicy` 接进 handler（并删 `catch(SecurityException)` 吞异常 + 假 MEID 分支） |
| `deviceProfiles` / `registerProcessPid` | **未接线**（无生产调用者，`SystemServiceProxyManager.kt:289` 注释写明） | 先补调用点，否则 handler 永远走 fallback |
| `ANDROID_ID` | **半接线**：`ContentResolverProxy` 已装、`handleSettingsQuery` 读 `settingsOverrides`；`setSettingsOverride` 无调用者；`IdentitySpoofingEngine` 只 `initialize()`（其余死代码） | 骨架更好（per-guest + 文件源）；实现时搬旧生成算法、`IdentitySpoofingEngine` 标废弃 |
| 权限视图 | **部分接线**：`VirtualPermissionManager` 已 `initializePermissions`+`grantAllPermissions`；`PackageManagerProxy.handleCheckPermission` 返回 0（auto-grant）；**`Context.checkSelfPermission`（PermissionManager/AMS）无代理** → 探针 -1 | 骨架决策更好；接 `checkSelfPermission` 路径 + 把 `return 0` 改走 `GuestPermissionPolicy` |
| `networkType` | **已接线**：`handleGetNetworkType` 硬编码 13 | 改原 handler（真机/Gaia=20） |
| `WifiInfo.getMacAddress` | **已接线但失效**：`installWifiProxy` 取 `getDeviceProfile(currentGuestPackage())`（key 错）+ `deviceProfiles` 空 | 先修权限视图，再改 profile key |
| `Build.getSerial` / `Build.*` | **未接线**（`IdentitySpoofingEngine.spoofSerial/spoofBuildFields` 无调用者） | 不要直接接 `applyDeviceProfile`（全局改 Build） |

**骨架已落（2026-12-15，容器 `2fa216e`，零行为变化）**：
`core/model/.../identity/DeviceIdentity.kt`、`DeviceIdentityDeriver.kt`、`IdentityFile.kt`、`DeviceIdentifierPolicy.kt`、`GuestPermissionPolicy.kt`，
`core/virtualization/.../identity/GuestProcessIdentity.kt`；`GuestApplicationBinder.bindApplication` 挂 `install` 占位；`CmdReceiver` 增 `IDENTITY_GEN/SHOW/SET` 占位（只记 `state=stub`）。
镜像文档：`../代码镜像/core/model/identity/*.md`、`../代码镜像/core/virtualization/identity/GuestProcessIdentity.md`；变更记录：`../输出/变更/20261215-容器设备身份与标识策略骨架.md`。

**已实现（2026-12-15 晚，见 `../输出/变更/20261215-容器设备身份实现进度.md`）**：
`6eea47f` 纯逻辑+单测；`5f0d3b6` 接线（Telephony `DeviceIdentifierPolicy`、`ActivityManagerProxy.checkPermissionForDevice`、PM `checkPermission`、`GuestProcessIdentity` 读文件、`CmdReceiver IDENTITY_*`、wifi profile key）；`17d92a2` 编译修复；
`00717b2` `Build.getSerial` 代理（`device_identifiers`）、`ANDROID_ID` 写 `Settings$Secure.sNameValueCache.mValues`、旧 `IdentitySpoofingEngine` 标 `@Deprecated`。
**仍未实现**：`IPermissionManager.checkPermission` 代理、`deviceProfiles`/`registerProcessPid` 生产调用点、`Build.*` 字段 spoofer、签名/MAC/AAID。
