# 调研：deepseek 内嵌 SDK 的环境/虚拟化检测手段（2026-12-16）

> 触发：用户 2026-12-16 晚——deepseek 容器内仍崩（`oz6.H0` 的 `oz6.s` NPE）；观察到「deepseek 可借『隐私政策』链接打开外部 via」；要求联网调查对应几种 SDK 的检测手段并整理文档。
> 依据：之前容器内 deepseek 数据目录（`files/virtual/data/com.deepseek.chat_…/files/`、`shared_prefs/`）与 `debug-trace.log`（`tools/tmp/ds-trace-1804.txt`、`ds-trace.txt`）；公开资料检索（文末链接）。

---

## 一、deepseek 里见到的 SDK（来自容器内数据目录/权限/组件）

| SDK / 家族 | 痕迹（容器内 deepseek 数据/组件） |
| --- | --- |
| **字节 AppLog（设备注册/埋点/设备标识）** | `shared_prefs/…_applog_stats.xml`、`…_ug_install_settings_pref.xml`、`…_cloudms.conf.xml`、`…_header_custom.xml`、`…_kd.xml`、`snssdk_openudid.xml`、`…_seq.xml`；组件 `com.bytedance.applog.migrate.MigrateDetectorActivity`、`com.bytedance.applog.collector.Collector` |
| **字节 APM / APMInsight（崩溃/性能监控）** | 目录 `files/apminsight/`、prefs `…__apm_global_cache.xml`；组件 `com.bytedance.frameworks.core.apm.contentprovider.MonitorContentProvider`、`com.bytedance.apm6.traffic.TrafficTransportService` |
| **火山引擎 Vlog（日志/埋点）** | 目录 `files/Vlog/`、`files/volc_log/`；`com.volcengine.*`/`com.bytedance.volc*` 类（日志 sdk） |
| **号码认证（天翼/秒验 `cn.fly`）** | `cn.fly.id.NFlyIDSYActivity`、`cn.fly.FlyProvider`；依赖 SIM/运营商信息 |
| **腾讯 LiteAV / TRTC（音视频）** | `com.tencent.liteav.audio2.permission.PermissionActivity`、`com.tencent.rtmp.video.TXScreenCapture$…`、`com.tencent.rtmp.video.ScreenCaptureService`、`com.deepseek.feature.call.foreground.CallForegroundService` |
| **GMS / AndroidX Credentials** | `com.google.android.gms.auth.api.signin.internal.SignInHubActivity`、`androidx.credentials.playservices.HiddenActivity` |
| 其它 | `com.bytedance.applog.migrate` / `com.bytedance.frameworks…`、`com.bytedance.apm6.*`、`com.tencent.qq…`（腾讯系）等 |

---

## 二、这些 SDK 常做的环境/设备检测（公开资料 + 本机观测）

### 2.1 字节 AppLog（设备注册 / 设备指纹采集）

- **设备标识采集清单**（官方文档）：IMEI/MEID、IMSI、**OAID**、**Android ID**、MAC 地址、**Serial**、广告 ID（GAID）、机型/品牌/系统版本、运营商、屏幕、语言等；`trackBlackList` 可关（`IMEI_MEID`、`MAC_ADDRESS`…）。设备注册生成 `did`（设备 ID）/`iid`（安装 ID）/`ssid`。
- **容器现状**：
  - IMEI/MEID/IMSI/Serial → 已按 `DeviceIdentifierPolicy` 抛 `SecurityException`（真机 Android 10+ 无权限同样抛）；
  - OAID → vivo 通道三家一致（`e8…b4`）；Android ID → 已派生；MAC → `wifi.mac` 已按 guest 权限视图（视图拒绝 → SecurityException）；
  - 设备标识一致性（字段组合）→ 与真机可解释。
- **敏感点**：AppLog 初始化还会取 `getPackageInfo(自己)` 的 versionName/versionCode、`getApplicationInfo`、`Build` 字段等（见 §2.4 的 PackageInfo 差异）。

### 2.2 风控 / 设备指纹（容器 / 多开 / 虚拟环境检测，公开方案汇总）

公开的「多开/虚拟环境」检测手段（多开安全研究、春秋检测、风控 SDK 文章）：

| 维度 | 手段 | 容器对应现状 / 检测面 |
| --- | --- | --- |
| **包/身份** | `getPackageInfo(宿主包)`（如 `com.nextvm.app`）是否存在；`getPackageInfo(自己)` 的 `applicationInfo.uid` / `sourceDir` / `dataDir` / `className` / `metaData` | 宿主包查询：现已仅 WebView 调用方映射（其它 null）；**自己 PackageInfo 的 sourceDir/dataDir 含 `com.nextvm.app`、uid=0、className=null、metaData=null、receivers 空**（见 `SelfPkgInfoStep` 探针新项） |
| **路径** | `/proc/self/maps` 搜可疑路径；私有目录/APK 路径（`/data/user/0/<pkg>/…` 与自身包名不一致）；`/data/app/…` 是否指向真实安装 | 容器 APK 在 `/data/user/0/com.nextvm.app/files/virtual/apks/<guest>_<ts>.apk`，与 guest 包名不一致；maps 里会带该路径 |
| **进程/uid** | `/proc/self/cgroup` 格式（`uid_x/pid_y`、`apps/uid_x/pid_y`）；`parallel`/`clone` 探针（如 cgroup/进程名含 clone）；同一 uid 下进程数/未知进程（`ActivityManager.getRunningAppProcesses` / `/proc`） | 容器同一 uid（u0_a414）下有多个 guest 进程（`:pN`）→ 「同 uid 多进程」信号；guest 进程名/`cmdline` 被改为 guest 包名（已处理），但 `/proc` 里兄弟进程（其它 guest）仍可见（若未过滤） |
| **root/hook** | `su` 存在、`TracerPid`（`/proc/self/status`）、maps 中的 `xposed`/`frida`、类加载器/栈（Xposed/LSPosed/EdXposed）、`ro.build.tags`/`ro.debuggable` | 容器不 root 但跑 **hook 框架（我们自己的 PLT/Java 代理）**；`/proc/self/maps` 里是我们的 native 库（容器 so）；app 可通过 `maps`/`dl_iterate_phdr` 见额外 so（需评估是否暴露） |
| **签名/重打包** | 比较 `PackageInfo.signatures` / `signingInfo` 与预期；APK 路径/签名校验 | 已修：`signatures` 现由 SigningBlock 解析（证书一致）；`signingInfo` 仍可能 null（待补） |
| **模拟器/云手机** | `Build` 字段、传感器/CPU 特征、`ro.kernel.qemu`、`/dev/qemu_pipe`、`/proc/cpuinfo` | 容器与真机同一 `Build`（不像模拟器），但模拟器检测常和「虚拟环境/多开」并用 |
| **Play Integrity / KeyStore attestation** | `hasSystemFeature(android.hardware.keystore.app_attest_key)`；用 AndroidKeyStore 生成带 attestation 的密钥，校验证书链（verified boot / SELinux / bootloader 状态）；Play Integrity API（token 在服务端核验） | trace 中 deepseek 调了 `hasSystemFeature(app_attest_key)=true`；但**容器内 KeyStore attestation 是否可用/链是否有效**未验证（旧假说 C）；若 SDK 拿到 false/失败可能走不同分支 |
| **设备指纹一致性** | 多来源交叉校验（IMEI/IMSI/OAID/Android ID/MAC/Serial/GAID 与设备其它字段的一致性、多开/容器常见「部分缺失/异常」） | 设备标识已对齐真机异常语义；但 **PackageInfo 路径/uid 等字段不一致** 会形成「不真实」指纹 |

### 2.3 APM / APMInsight（字节崩溃/性能监控）

- 安装 `UncaughtExceptionHandler`（deepseek 崩前 trace 出现 `handleApplicationCrash`）；采集内存/卡顿/崩溃栈、`getMemoryInfo`。
- 初始化时会取 `getPackageInfo(自己)`（版本）、`getApplicationInfo` 等用于归因；崩溃后上报。
- 对本项目的意义：**崩溃一旦发生，SDK 会捕获并上报 → 若初始化链里 SDK 单例未被赋值（`oz6.s`），可能主线程定时回调 NPE**（与 `oz6.H0(long)` 一致：`H0` 看名字像「定期任务/心跳/策略检查」）。

### 2.4 PackageInfo 差异（我们自己的检测面，见上一轮）

上一轮已列（guest 查自己 `getPackageInfo`）：`sourceDir/dataDir/nativeLibraryDir` 含 `com.nextvm.app`、`applicationInfo.uid=0`、`className=null`、`metaData=null`、`receivers` 空、`services/providers` 的 `applicationInfo=null`、组件详情（exported/theme/intentFilters）缺失、`PackageInfo.permissions` 空、`requestedPermissionsFlags` 缺 `REQUIRED`、`signingInfo` 可能 null。→ **正是风控 SDK 常读的字段**（新探针 `PKGINFO` 步骤已覆盖）。

### 2.5 号码认证（`cn.fly`）与 LiteAV

- `cn.fly`（天翼/秒验）：需要运营商/SIM 信息（`getSimOperator`、`getSubscriberId`、`getLine1Number` 等）与数据网络（蜂窝）→ 容器里没有真实 SIM/运营商（`getSubscriberId`/`getSimSerial` 抛 `SecurityException`、`getNetworkType=20` 是真实蜂窝值？）→ 失败并降级（可能被风控记为异常）。
- 腾讯 LiteAV/TRTC：录音/录屏（MediaProjection）/相机权限与真实硬件 → 容器中 `hasSystemFeature` 说 wifi/摄像头等为 true，但真实采集可能失败；**不是环境检测主路**。

---

## 三、与 deepseek 崩溃（`oz6.H0` / `oz6.s` null）的关联假说

- 崩因未变：`NullPointerException: Attempt to read from field 'hl6 oz6.s' on a null object reference in method 'boolean oz6.H0(long)'`（主线程 / Compose 首帧 draw）。
- 现已知的容器侧异常点（**按「可能打断初始化链」排序**）：
  1. **KeyStore attestation**（`hasSystemFeature(app_attest_key)=true` → 后续可能去生成/校验 attestation 密钥；容器 KeyStore 若不可用 → 异常被吞/分支中断）；
  2. `getHistoricalProcessExitReasons -> null`（真机读自己是列表；容器里 `Permission Denial` 被 AMProxy 吞成 null）——若 SDK 初始化读它并 NPE/分支；
  3. **PackageInfo 字段残缺**（sourceDir/dataDir 含容器、uid=0、className/metaData=null、receivers 空）——风控/设备指纹 SDK 若以这些字段建索引/校验，可能异常或被判为异常环境后跳过初始化；
  4. `resolveIntent(MAIN, pkg=null) -> null`（可能影响 SDK 判断 launcher/自身）；
  5. `getExternalStorageDir` 返回沙箱路径（含 `com.nextvm.app`）；
  6. `getPackageInfo("com.tencent.mm")` 可见（用户已允许；仅指纹差异）。
- **未发现** `getPackageInfo("com.nextvm.app")` 直接导致崩的路径（已被映射/隐藏）；签名字段也已修（A 假说排除）。

---

## 四、「隐私政策链接打开外部 via」现象

- 现象：deepseek 隐私政策弹窗/页面中的链接点击后，打开的是**外部 via**（宿主设备默认浏览器），而不是容器内 WebView。
- 原因（容器设计）：`ActivityManagerProxy.handleStartActivity` 对 `ACTION_VIEW`（https 链接）按跨包/白名单放行 → 由宿主系统默认浏览器（via）处理；容器内 WebView 的 `file://`/外链拦截策略不覆盖该 `ACTION_VIEW` 分支。
- 与真机的比：真机上若默认浏览器是 via，点隐私政策链接同样会打开 via（外部浏览器）→ 现象一致；但如果是应用内 WebView/Custom Tab，容器会跳外部 → 行为差异（对 deepseek 的「隐私政策页」它可能是外部链接 → 真机也走浏览器）。
- 记录价值：说明 **`ACTION_VIEW` 跨包启动白名单**在容器里是生效的（via 在宿主全局白名单/`hostPackages`）；也是「deepseek 尚未进入主流程就被外部浏览器接走」的一条路径。

---

## 五、下一步可验证清单（对应检测面）

| # | 验证 | 方法 |
| --- | --- | --- |
| 1 | KeyStore attestation（`app_attest_key`）在容器内是否可用/是否抛 | 探针加项：`KeyStore.getInstance("AndroidKeyStore")` 生成带 attestation challenge 的密钥，读证书链（或用现成 `KeyAttestation` 检查）；或先看容器 `debug-trace.log` 里 deepseek 调 KeyStore 的异常 |
| 2 | `getHistoricalProcessExitReasons` 真机语义（自身包 → 列表） | `ActivityManagerProxy` 对 `com.deepseek.chat` 自己返回空列表/或实现 DUMP 语义（待改） |
| 3 | PackageInfo 字段补齐 | `SelfPkgInfoStep`（本轮已加）跑宿主/容器/Gaia 对照；修 uid/className/metaData/sourceDir/receivers/组件详情/signingInfo |
| 4 | 进程/uid/路径类检测（cgroup、maps、同 uid 进程） | 探针加 `/proc/self/cgroup`、`/proc/self/maps`（搜 `nextvm`）、`/proc/self/status`（TracerPid）、同 uid 进程数 |
| 5 | 新探针 `SelfPkgInfoStep` 三方对照 | 宿主 / 容器（新容器 `a686e7b`）/ Gaia 跑探针，比 `PKGINFO` 行 |

---

## 六、参考（公开资料）

- 字节 AppLog / DataFinder Android SDK 文档（设备标识采集：IMEI/MEID、OAID、Android ID、MAC、Serial、`trackBlackList`）：BytePlus / 火山引擎 DataTester Android SDK 文档。
- 多开/虚拟环境检测：`Chunqiu-Detector-Problem-solution`（`/proc/self/cgroup` 正则、parallel/clone 探针）；《Android 多开应用安全研究综述》（`/proc/self/maps`、同 UID 进程、私有目录路径不一致）。
- 设备指纹/风控信号（`zl-device-risk`）：cgroup/进程名含 `clone` → `SYS_CLONE`。
- Play Integrity / KeyStore attestation（`app_attest_key`；`IR0NBYTE/playIntegrityFixDetector`、Mobile App Attestation 资料）。
- 号码认证（`cn.fly` / 秒验）：预登录/登录需要手机网络环境。
