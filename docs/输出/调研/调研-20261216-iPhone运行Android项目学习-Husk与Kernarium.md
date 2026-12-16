# 调研：iPhone 上运行 Android 的两个开源项目（Husk / Kernarium）

> 触发：用户（2026-12-16）「网络上有成功的在 iPhone 模拟安卓的模拟器，参考它成功模拟什么行为，克隆代码到本地学习」。
> 本地克隆（`_ref/`，均浅克隆 `--depth 1`，公开仓库，只读学习）：

| 项目 | 仓库 | 本地路径 | HEAD | 日期 | 大小 |
| --- | --- | --- | --- | --- | --- |
| **Husk** | https://github.com/Leviidev/Husk | `_ref/Husk` | `a1c8039` | 2026-12-11 | ~43 MB |
| **Kernarium**（含 Andarium） | https://github.com/imxieyi/Kernarium | `_ref/Kernarium` | `7c5d338` | 2026-12-15 | ~160 MB |

---

## 一、两条路线（与我们完全不同的一类）

| | Husk | Kernarium → Andarium |
| --- | --- | --- |
| 路线 | **QEMU TCG 全系统**（LineageOS guest）+ 实验性 **翻译层**（不启动 Android，直接跑 APK：ART + 框架 Java 重实现 + bionic shim） | **User-mode Linux（UML）**：真 Linux 6.18 内核编译成 arm64 原生在 iOS 上跑，**只有用户态**用 iSH 风格解释器/JIT（arm64 / arm32 / x86_64）→ 跑**完整 Android 17（LineageOS 24）** |
| 图形 | QEMU `DisplayChangeListener` → `CAMetalLayer`（触摸 → `qemu_input_queue_abs/btn`） | KosmicKrisp（Vulkan→Metal）、Zink（GL/GLES→Vulkan）、VideoToolbox 硬件编解码 |
| 关键限制 | iOS 无 Hypervisor → 只能用 TCG；JIT 需 StikDebug/`brk` 一次性授予 split-W^X | 无 hypervisor；内核原生（不走模拟），代价是用户态解释（可 JIT） |
| 状态 | QEMU 路线可跑；翻译层只到 M0（**还打不开 app**） | **已成品**（App Store 曾上架后因「复制 Android 系统」被下架，现侧载；有正式 release） |

> 对我们最有价值的是 **Kernarium/Andarium**（真的把完整 Android 跑在 iPhone 上），Husk 主要贡献是「翻译层」的 ABI 问题清单（bionic↔Darwin、页大小 16K、`svc #0` 系统调用、thread register 等）。

---

## 二、它们「成功模拟了什么行为」（Kernarium/Andarium 的实测与测试探针）

它们的做法是 **真系统镜像（LineageOS 24 / Android 17）+ 虚拟硬件**，所以 Android 框架层行为**天然真实**（权限模型、Binder、包管理、ART、SELinux enforcing、隐藏 API 策略、通知等）；要「模拟」的是**硬件与外设**，以及**明确不声明**的硬件。

### 2.1 已实现/已验证的能力域（`tests/integration/android/` 的 11 个 probe 目录）

| 探针域 | 验证内容（README 要点） |
| --- | --- |
| `motion` | 前台 APK 用 `SensorManager` 读**加速度计 / 陀螺仪**；另有 `compass` 模式读磁力计与旋转矢量（`files/compass.json`，200ms 间隔）。注意：**普通 shell uid 的传感器订阅在空闲后会被 Android 停用** → 必须前台 App |
| `location` | 前台 APK 用 `LocationManager` 读 **gps provider**、卫星状态与 NMEA，按启动参数 `fine / approximate / coarse / none` 判定期望（**测试源是合成的，不读真实位置**；权限期望与回调顺序有规则） |
| `storage` | `StorageStatsManager` / primary-storage helpers 与 `StatFs`（`/data`、`/system`、`/system_ext`、`/product`、`/vendor`、`/odm`）**精确一致**（读隐藏 API 需 `hidden_api_policy=1`） |
| `webgl` | WebGL 负载（GPU：Vulkan→Metal） |
| `sms` | **SMS 接收**（Telephony 只做这一块；其余电话能力不声明） |
| `bluetooth` | 仅在 host 传 Bluetooth LE 时出现 |
| `gamepad` / `keymouse` | 手柄 / 键鼠输入（virtio input） |
| `speech` / `locale_speech` | TalkBack / eSpeak NG / libsonic，语言与语音 |
| `microg` | **签名伪装**（restricted signature spoofing）：只对 `com.google.android.gms` / `com.android.vending` + microG 自己的签名 + `fake-signature` meta-data 才显示 Google 证书；不满足（如 AOSP test key 签的同名包）→ **报告自己的签名**（`signatures` 与 `signingInfo` 两个 API 都要一致）；无安装则两者都不报 |

### 2.2 虚拟硬件清单（`docs/README.md` / `android/lineage-24/README.md`）

- **GPU**：Virtio GPU（Vulkan 1.4 / GL 4.6 / GLES 3.2）；**视频**：Virtio video（H264/HEVC/VP9，VideoToolbox）；**相机**：Virtio camera（含 **synthetic camera**、静态照片、标定元数据）；**音频**：Virtio sound（播放节拍、null 输出、采集/麦克风）；**定位**：Virtio GNSS（`/dev/gnssN` + NMEA epoch）；**输入**：触摸屏、硬键盘、鼠标、手柄；**vsock**（adbd）；**block**：UBD 虚拟盘 + GPT（**恰好两块盘**：system + data）；**网络**：Linux 网络栈 + libslirp；**蓝牙**：host 开启才传。
- **不声明（`Hardware not advertised`）**：Telephony（除 SMS 接收）、NFC、UWB、Thread、biometric、secure element、USB、Trusty；蓝牙 / haptics / 相机只在 host 启用时才出现；**Settings 也同步裁掉这些页面**。
- 产品身份：`lineage_andarium`（brand `Andarium`、manufacturer `Kernarium`、device `andarium`、`Build.SOC_MANUFACTURER=Kernarium`、`SOC_MODEL=Virtual CPU`）；**ABI**：64 位系统 + 32 位 app ABI（zygote64_32，32 位 zygote/WebView 只在需要时起）；编译目标 ARMv8.2-A + LSE + dotprod，**不请求 PAC/SVE/MTE**；4 KiB 页内核。
- 安全性：`user` 构建 **SELinux enforcing**、`ro.debuggable=0`、无 su；仅调试用 `hidden_api_policy=1`（probe 运行后恢复）。

---

## 三、与我们（Android-on-Android 容器）的可借鉴点

| 主题 | 他们的做法 | 对我们 |
| --- | --- | --- |
| 模拟范围 | 「真系统」→ 框架行为不用模拟；只模拟**硬件/外设**，且**明确列出不声明的硬件**并裁掉对应设置页 | 我们走「同一系统 + 代理」路线，需要模拟的是**身份/权限/环境**（包名、签名、权限视图、设备标识、ANDROID_ID/OAID、路径、系统服务）。可学的：维护一张**「guest 可见能力 / 不声明能力」清单**（对应我们的「不代理=默认允许」与「哪些服务必须代理」三问） |
| 签名伪造 | `microg`：**精确白名单**（包名 + 签名 + meta-data）才伪造证书；不满足 → 报**自己的**签名；两个 API（`signatures` / `signingInfo`）一致 | 对应我们 `PackageInfo.signatures` / `signingInfo` 的 A 假说（deepseek 崩前 `getPackageInfo(自己, 0x40)`）：**要么两者都正确填（与真机一致），要么不伪造**；不要只填一个/给 null。可仿其「同名同签名的 decoy 包 + 正反两面 probe」验收 |
| 存储统计 | 专门验证 `StorageStatsManager` 与 `StatFs` 各挂载点**精确一致** | 容器里 guest 读 `/data` 容量/`StatFs` 目前报的是宿主真实值（或虚拟化的沙箱）→ 可列清单项做一致性检查（探针补一项） |
| 权限 + 数据一致性 | `location` probe 按 `fine/approximate/coarse/none` 同时验**权限期望 + 回调 + 数据** | 对应我们刚做的 `getLine1Number`/`wifi.mac` 权限视图：**权限与数据必须一致**（拒绝就抛异常而不是返回假值/空串）——与「异常被吞」记录同一结论 |
| 前台/uid 语义 | `motion`：**应用必须前台**，shell uid 的空闲 sensor 订阅会被 Android 停用 | 提醒我们：guest 的传感器/剪贴板/定位等在后台的停用是**系统行为**（与 `Application` 前后台、uid 能力有关），不要用「后台也能用」去判容器好坏 |
| 编码问题清单（Husk 翻译层） | bionic↔Darwin 的 `stat/dirent/sigaction/errno/flag`、`pthread_mutex_t` 40 vs 64、`__sF`、`svc #0` 内联系统调用、`TPIDR_EL0`（stack-protector cookie）、16 KiB 页、x18、32 位无法原生 | 我们共享内核（无 ABI 翻译问题），但**16 KiB 页/4K 页**这条与「`targetSdk 36` / Android 15 的 16K 兼容要求」有关（我们设备是 4K 页） |
| 测试组织 | 每个能力域一个 **probe APK**（独立 `result.json` 输出 + 驱动脚本），在 release 镜像中**不安装** | 与我们 `com.sandbox.probe` + 探针报告/`golden` 思路一致；可对照其**按域拆 probe**（motion/location/storage/webgl…）的粒度，把我们的探针组收拢成「域 → 结果文件」 |
| 系统行为演进 | 用真系统 → 新 Android 行为自动继承；代价是内核/CPU/GPU/外设仿真成本高 | 我们的代理语义需要**持续维护**（targetSdk/权限/签名/服务变更）——印证用户「targetSdk 持续兼容困难」的判断；可以把 androidx 作为「按设备 API 分支」的成熟依赖，但仍需自己在容器侧把**字段**给对（见上一轮 `targetSdkVersion` 分析） |

---

## 四、没有借鉴价值的点（明确不做）

- 不采用 QEMU/UML 全系统仿真：我们的宿主本身就是 Android，不需要虚拟 CPU/内核；而且全系统方案在 iOS 上依赖无 hypervisor 的 TCG/解释器，性能与合规（下架、侧载）都是另一条产品线。
- 不学 Husk 的翻译层（仍是实验 M0）：它让「同一套 Java 框架重实现 + bionic shim」承担兼容——工作量远大于我们的代理方案。

---

## 五、可落到我们计划里的下一步（未开工）

1. **能力声明清单**（仿 `Hardware not advertised`）：列「guest 可见能力 / 不代理即允许 / 不声明」三类，回写 `docs/主题/册-安全权限与豁免.md` 与差异核对 §3.5。
2. **签名一致性**（对应 deepseek A 假说）：`PackageInfo.signatures` 与 `signingInfo` 同时给对（或都不伪造）；参考 `microg` probe 的正/反例验证（同名包 + AOSP test key → 报自己的签名）。
3. **存储统计一致性 probe**：`StatFs(/data)` vs `StorageStatsManager`（+ 虚拟 sdcard 的容量口径）。
4. **权限↔数据一致**：把本轮「拒绝就抛 SecurityException」的原则扩展到所有权限相关 API（对应 §3.5 的三问）。
