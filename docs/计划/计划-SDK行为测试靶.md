# 计划：用开源库做 SDK 行为测试（2026-12-13，v2 简化版）

> 用户 2026-12-13：「我认为使用**开源代码加上检测结果输出**即可」。
> ⇒ **放弃自建 FakeSdk 靶**，改为「集成现成开源库 + 收集它们自己的输出」。
> 关联：`../设计/设计-SDK拦截与自研native路线.md`（合并版）、`../设计/设计-检测拦截的过程与结果.md`（C1–C8）。

---

## 一、方案（v2）

**不写检测逻辑，只用现成开源库，把它们的输出收上来。**

| 开源库 | 覆盖的检测面 | 它会自己输出什么 | 许可证 |
| --- | --- | --- | --- |
| **[RootBeer](https://github.com/scottyab/rootbeer)** | root 检测（Java + Native 双重） | `isRooted()` / `isRootedWithBusyBoxCheck()` 布尔 + 各子项 | Apache-2.0 |
| **[Android-Emulator-Detection](https://github.com/gmh5225/Android-Emulator-Detection)** | 模拟器检测（Build 属性 / 特征文件） | `isEmulator()` 布尔 + 命中项 | MIT |
| **[Sentry Android SDK](https://docs.sentry.io/platforms/android/data-management/data-collected/)** | **设备上下文自动采集**（manufacturer/model/architecture/boot time/内存/**emulator status**） | `beforeSend(event)` 里的 `contexts.device` / `contexts.os` | MIT |
| **[device_trust](https://pub.dev/packages/device_trust)**（Flutter，Android 侧实现可读） | root / emulator / **Frida/hook** / debugger | 分数 + 逐项布尔 | MIT |
| **我们的 `ProbeIdentityActivity`**（已有） | 设备身份（androidId/IMEI/TAC/MAC/运营商/权限态） | `files/identity-probe.txt` | 本项目 |

**这些库的共同点**：不混淆、源码可读、**自带判定结果**，正好满足"开源代码 + 检测结果输出"。

---

## 二、载体：新建一个极小的 `sdktest` 模块

> 为什么不塞进探针：`probe/AndroidManifest.xml` 顶部写明「**刻意不引入任何第三方依赖（含 androidx）**，
> 以保证『直接安装』与『作为 guest 导入容器』两种场景行为一致」—— 塞 SDK 会破坏这条约束。

```text
sdktest/                                  ← 新模块，applicationId = com.nextvm.sdktest
 ├─ build.gradle.kts                      依赖：rootbeer / sentry-android-core / emucheck
 └─ MainActivity.kt（约 120 行）
      runRootBeer()        → 写 root 判定 + 子项
      runEmulatorCheck()   → 写模拟器判定 + 命中项
      runSentry()          → init(isDebug=true) + beforeSend 把 event JSON 落文件
      writeAll()           → files/sdktest.log（一项一行，可 grep）
```

输出格式（与探针/诊断风格一致）：

```text
S sdkcheck lib=rootbeer verdict=ok|rooted detail="checkRootManagementApps=false checkSuExists=true"
S sdkcheck lib=emulator verdict=ok|emulator detail="Build.MODEL matched 'vivo' → no"
S sdkcheck lib=sentry device.manufacturer=vivo model=V2463A arch=arm64-v8a emulator=false
S sdkcheck summary host=… ok=3 suspicious=0
```

---

## 三、判据（宿主 vs 容器）

| 检测项 | 宿主（基准） | 容器（待测） | 若不同说明什么 |
| --- | --- | --- | --- |
| RootBeer `isRooted` | **false** | 若 true → **容器暴露了 root/su/特征文件** | 我们的路径重定向或 `/proc` 过滤有漏洞 |
| Emulator `isEmulator` | **false** | 若 true → **Build 或特征文件异常** | 我们改了 Build 或漏了某些文件 |
| Sentry `device.model/brand` | `vivo` / `V2463A` | 应相同 | 身份继承是否生效 |
| Sentry `emulator` | **false** | 若 true → 同上 | — |
| `ProbeIdentityActivity` 的 `ANDROID_ID` | 16 hex | 应不同（按 instance 派生） | 验证 A3 接线 |
| `ProbeIdentityActivity` 的 `getImei` | SecurityException | 应**同样**抛 | 验证 A1 修对 |

**这套判据的好处**：每条都是"开源库自己算出来的布尔/字段"，不需要我们写检测代码，也不用争论"我们的检测准不准"。

---

## 四、实施（两批就能出结果）

### B-1：模块 + 三个库跑在**宿主**（校准）

1. 建 `sdktest` 模块（`applicationIdSuffix` 注意别与探针撞）
2. 集成 RootBeer + EmulatorDetector + Sentry（假 DSN）
3. `assembleDebug` → 装宿主 → 读 `files/sdktest.log`
4. **判据**：`rootbeer=ok`、`emulator=ok`、`sentry emulator=false`
   - 若宿主就不 ok → 该库在此设备上本就不适用（例如 vivo 自带 root 管理 App），先记录下来，避免误判

### B-2：导入容器跑（出结果）

1. `INSTALL` + `LAUNCH_ACTIVITY` 跑 `sdktest`
2. 读容器内 `files/sdktest.log`（`run-as com.nextvm.app cat <instance>/files/sdktest.log`）
3. 对比 B-1 的基线 → **直接得到"容器在这三项上是否被识别"**

### B-3（可选）：换真实开源 app 回归

| 候选 | 说明 |
| --- | --- |
| **[SunnyBeach](https://github.com/anjiemo/SunnyBeach)** | Kubernetes 开源客户端，集成 **UmengSDK（友盟）**，可测国内统计 SDK |
| **[ACRA](https://github.com/ACRA/acra)** 示例 | 崩溃上报链路 |
| F-Droid 上带 Sentry 的 app | "真实开源 app"样本（F-Droid 政策允许 sentry/ACRA/bugsnag） |

---

## 五、与 v1（自建 FakeSdk）的差异（为什么简化是对的）

| 维度 | v1 自建 FakeSdk | **v2 开源库** |
| --- | --- | --- |
| 工作量 | 要写 8 类检测（约 600 行）+ 校准 | **只写集成与写文件（约 120 行）** |
| 检测可信度 | 自写 → 可能写错 | **成熟库 + 已被大量 app 使用** |
| 覆盖面 | C1–C8 全（但需自己实现） | root/emulator/device context（**不含 C1 栈检查、C2 forName 自引**） |
| 结论 | 过度设计 | ✅ **够用**（我们要先答"容器像不像真机"，不是"能不能骗过每一个检查"） |

**v2 的已知缺口**（诚实标注）：

| 缺口 | 影响 | 补法 |
| --- | --- | --- |
| 没有 C1（栈帧）/C2（`Class.forName` 自引）检测 | 无法量化"影子/类替换"的 Java 层暴露 | 将来若真做 D1/S1，再补这两条（届时才需要自写） |
| Sentry 不做"多开检测" | 测不了"同设备双实例" | 靠 `ProbeIdentityActivity` 的 ANDROID_ID 对比间接判断 |

⇒ 结论：**v2 先跑起来拿数据**；C1/C2 等到真要上 D1/S1 时再补，那时它们才有意义。

---

## 六、需要你确认

| # | 问题 | 建议 |
| --- | --- | --- |
| 1 | 新建 `sdktest` 模块（主仓库），还是并入 `probe`？ | **新建**（探针有"零第三方依赖"约束） |
| 2 | Sentry 用 `sentry-android-core`（不含 NDK，体积小）还是完整包？ | **core**（我们只关心 device context） |
| 3 | 先 B-1 校准再 B-2，还是直接 B-2？ | 先 B-1（否则宿主不 ok 时无法判定容器结果） |

---

## 七、**先测 maps：`maps` 探针（2026-12-13 用户要求，先于任何改动）**

> 用户原话：「针对 `/proc/self/maps` 扫描，应该**先用探针测出现在的数据，不要直接开始**」。

`/proc/self/maps` 是容器最容易暴露、也是改动风险最高的地方（见 `../架构/架构-设备指纹检测面与容器对抗面.md` §8.4 的 R-1～R-4）。
**在改任何黑名单/过滤逻辑之前，必须先量出"现在的数据长什么样"。**

### 7.1 新增探针项：`ProbeMapsActivity`

| 采集项 | 输出 |
| --- | --- |
| 总行数 | `maps.total=<n>` |
| **含 `nextvm` 的行数与样本** | `maps.nextvm.count=<n>` + 前 5 行 |
| **含容器包名路径的行数** | `maps.hostpath.count=<n>`（`/data/user/0/com.nextvm.app/...`） |
| **可疑关键字命中**（`frida`/`magisk`/`zygisk`/`shamiko`/`xposed`/`lsplant`/`dobby`/`substrate`/`virtualapp`/`sandbox`/`libprobe`） | 每个词一行 `maps.hit.<word>=<n>` |
| **可执行匿名段**（`--xp` 且路径为空或 `[anon:...]`） | `maps.anon.exec=<n>` + 样本 |
| **已加载 so 列表**（去重后的 basename） | `maps.sos=<n>` + 前 20 个 |
| `/proc/self/smaps` / `maps` 的可读性 | `maps.smaps.readable=true|false` |

输出：`files/maps-probe.txt`（与 `identity-probe.txt` 同风格，一项一行）。

### 7.2 判据（宿主 vs 容器）

| 指标 | 宿主（基准） | 容器（待测） | 差值说明什么 |
| --- | --- | --- | --- |
| `nextvm` 行数 | **0** | 若 >0 → **当前过滤已漏**（或过滤未生效） | 说明 `maps_line_visible` 没覆盖到这条路径 |
| 可疑词命中 | 0 | 若 >0 → 列出的词应进黑名单（U1） | 直接给出"该加哪些词"的**实测依据** |
| 匿名可执行段 | 少量（JIT） | 若显著更多 → 可能是我们的 hook 留下的痕迹 | D-2/inline hook 暴露 |
| so 列表里的容器库 | 0 | 若出现 `libprobe.so`/容器库 → 过滤缺口 | — |

### 7.3 为什么先做这个（而不是先改黑名单）

| 理由 | 说明 |
| --- | --- |
| 避免"猜着加词" | 现在黑名单 7 词是**凭经验**加的；实测能告诉我们**这台设备上真实命中什么** |
| 避免白改 | 如果容器内 `nextvm` 行数本来就是 0（说明过滤已生效），那 U1 就不是紧急项 |
| 建立回归基线 | 改完过滤后重跑，数字应下降 → **可验证** |
| 风险最低 | 只读，不改任何 hook |

### 7.4 与 B 批的关系

```text
M-1（先做）：ProbeMapsActivity → 宿主 + 容器各跑一次 → 拿到基线数字
B-1/B-2    ：sdktest（RootBeer/Emulator/Sentry）→ 拿到"判定层"基线
然后才动   ：U1 黑名单 / U2 dl_iterate_phdr —— 有数字支撑，改完可回归对比
```

---

## 八、Java 层能力对比操作单（2026-12-13，工具已就绪）

> 工具：`probe/src/main/java/com/sandbox/probe/ProbeJavaLayerActivity.java`（提交 `ce5f528`）。
> 约束（用户 2026-12-13）：**容器内 guest 没有"设备状态信息"（`READ_PHONE_STATE`）权限，不做完整测试** ——
> Telephony 类挂 `ProbeIdentityActivity`，本 Activity 只覆盖无权限可测的 Java 面。

### 8.1 探测项（5 组 60 项）

| 组 | 项数 | 关键项 |
| --- | --- | --- |
| A 身份与进程 | 13 | `ctx.packageName` / `proc.uid` / `ctx.appInfo.dataDir` |
| **B PackageManager（`#1`/`#2`）** | 8 | 同名 API 连调两次 → **看 Binder/PMS 缓存是否让结果不同** |
| C Context 路径 | 8 | `path.filesDir` / `path.dataDir` / `path.obbDir` |
| D 权限态 | 6 | 容器内预期全 `denied` |
| **E Binder 实现类** | 10 | ⭐ **`binder.*.class`** —— J1 动态代理会返回 `$Proxy…`，宿主返回 `Stub$Proxy` |
| **F 栈帧（前 8 帧）** | 1 | ⭐ 看有没有 `$Proxy` / 容器类 |
| G ClassLoader | 5 | `cl.self` / `cl.self.toString` |
| H 文件可见性 | 8 | `/proc/self/maps`、`/system/bin/su`、`/sdcard` |
| I 设备信息（无权限） | 14 | `dev.androidId` / `Build.*` / `memoryInfo` / `networkOperator` |

### 8.2 步骤

**前置**

```powershell
$S='10AFA8169Z0039G'
adb -s $S devices                       # 必须看到 device
adb -s $S shell "appops get com.nextvm.app MANAGE_EXTERNAL_STORAGE"   # 导入通道需要 allow
```

**步骤 1：下载 + 校验（三道，防 GitHub Actions 缓存导致旧产物）**

| # | 校验 | 命令 / 判据 |
| --- | --- | --- |
| 1 | **cache-hit 状态** | 看 #90 日志 `Cache Android SDK` / `Cache Gradle home` 的 `cache-hit`；两者都只缓存**工具与依赖**，不含 `probe/build/` ⇒ 命中不影响代码 |
| 2 | **asset 名含新 sha** | `probe-main-<commit7>-arm64-v8a.apk`，`<commit7>` 必须 = `ce5f528` |
| 3 | **装后 versionName** | `adb shell dumpsys package com.sandbox.probe \| grep versionName` → 应含新 sha |

```powershell
$env:GH_PROXY_MODE='proxy'; $env:GH_TOKEN_PURPOSE='content'
node tools/release/gh-api.mjs --asset probe-main-ce5f528-arm64-v8a.apk dist/probe-ce5f528.apk
adb -s $S install -r dist/probe-ce5f528.apk
```

**步骤 2：宿主跑（基线）**

```powershell
adb -s $S shell "am start -n com.sandbox.probe/.ProbeJavaLayerActivity"
Start-Sleep -Seconds 3
adb -s $S shell "run-as com.sandbox.probe cat files/java-layer.txt" > probe-reports/java-layer-host.txt
```

**步骤 3：容器内跑（待测）**

```powershell
adb -s $S push dist/probe-ce5f528.apk /sdcard/Download/probe-ce5f528.apk
adb -s $S shell "am broadcast -n com.nextvm.app/.CmdReceiver -a com.nextvm.cmd.INSTALL --es path /sdcard/Download/probe-ce5f528.apk"
# 等 INSTALL 完成（读 CmdReceiver 输出）
adb -s $S shell "am broadcast -n com.nextvm.app/.CmdReceiver -a com.nextvm.cmd.LAUNCH_ACTIVITY --es pkg com.sandbox.probe --es activity com.sandbox.probe.ProbeJavaLayerActivity"
Start-Sleep -Seconds 6
# 取容器内 guest 的 files 目录
adb -s $S shell "run-as com.nextvm.app sh -c 'ls files/virtual/data | grep probe'"
adb -s $S shell "run-as com.nextvm.app cat files/virtual/data/com.sandbox.probe_<ts>/files/java-layer.txt" > probe-reports/java-layer-container.txt
```

**步骤 4：对比**

```powershell
node tools/tmp/compare-java-layer.mjs probe-reports/java-layer-host.txt probe-reports/java-layer-container.txt
```

### 8.3 判据（重点看五处差异）

| # | 项 | 宿主（基线） | 容器（预期） | 若不同说明 |
| --- | --- | --- | --- | --- |
| **1** | `binder.pm` / `binder.activity` 等 | `…IPackageManager$Stub$Proxy` | **`com.sun.proxy.$Proxy…` 或容器类** | ⭐ **J1 代理被 `getClass()` 看穿** |
| **2** | `stack.frames` | 全是 `com.sandbox.probe.*` + framework | 若出现 `$Proxy` / `com.nextvm.*` | ⭐ **栈痕迹**（比 1 更硬，因为栈是运行时真相） |
| **3** | `pm.*#1` vs `#2` | 两次一致 | 若 `#1`/`#2` 不同 | Binder/PMS 缓存导致首末次不一致 → 本身是可检测信号 |
| **4** | `path.filesDir` 等 | `/data/user/0/com.sandbox.probe/…` | 很可能 `/data/user/0/com.nextvm.app/files/virtual/data/…` | **方案 A（真路径）的固有暴露**（已知取舍） |
| **5** | `dev.androidId` | 16 hex | 应与宿主**相同**（U4 未接线） | 确认 U4 缺口真实存在 |

### 8.4 已知不需要测的（用户 2026-12-13 明确）

| 跳过项 | 原因 |
| --- | --- |
| `getImei` / `getSubscriberId` / `getSimSerialNumber` | 容器内无 `READ_PHONE_STATE`；且真机也拿不到（已实测） |
| `getLine1Number` | 同上（形态取决于权限，留给 PermissionProxy 之后） |
| `WifiInfo.getMacAddress` | 需 `ACCESS_WIFI_STATE`，容器内无 |

---

## 九、探针改造：环境检查默认执行 + 双通道输出（2026-12-13 用户要求）

> 用户：「探针的环境检查**改为默认执行**，结果写入磁盘，我计划在 **gaia 手动运行**之后，你获取结果」。

### 9.1 先答"Gaia 里写盘的正确方式"（读档结论）

`docs/archive/已完成过程记录-2026-11/记录-Gaia内WebView对照-W2正常与容器差异.md` §五 已实测：

| 路径 | 写入 | adb 能否取 |
| --- | --- | --- |
| `filesDir` → `/data/user/0/<gaia>/gaia/data/user/0/com.sandbox.probe/files/…` | ✅ OK | ❌ `Permission denied` |
| `externalRoot` / `externalFiles`（Gaia 镜像到自己的 `Android/data`） | ✅ OK | ❌ `Permission denied` |
| `run-as com.app.hider.master.pro.cn` | — | ❌ `package not debuggable` |
| 设备 root | — | ❌ 无 `su` |

> **⇒ 结论：写盘在 Gaia 场景下取不到；`adb logcat -d -s <TAG>` 是唯一出口。**
> v1.13 的成熟做法是**跑完用 `R| ` 前缀把完整报告重放一遍**，一次 dump 就能拿全：
> ```powershell
> adb logcat -d -s WVP | Select-String "R\|" | ForEach-Object { ($_.Line -split 'R\| ',2)[1] }
> ```

### 9.2 改造设计

| 项 | 设计 |
| --- | --- |
| **触发** | `ProbeApplication.onCreate()` 调 `JavaLayerChecks.run(this)` —— **默认执行，不需要 `am start`**；Activity 保留为手动入口 |
| **采集** | 把 `ProbeJavaLayerActivity` 的九组逻辑搬进 `JavaLayerChecks`（纯职责：采集 + 输出） |
| **输出通道 1** | `files/java-layer.txt`（容器内 `run-as` 可取） |
| **输出通道 2** | `Log.i("PROBE_JL", "key=value")` 逐行（**Gaia 唯一出口**） |
| **输出通道 3** | 结束时 `Log.i("PROBE_JL", "R| k1=v1;k2=v2;…")` **重放**，按 ≤3 000 字符分批（logcat 单条约 4 000 字节上限） |
| **TAG** | `PROBE_JL`（与既有 `PROBE`/`WVP` 区分，便于 `-s PROBE_JL` 精确抓） |
| **开关** | 无（探针是测试工具，默认全跑）；但 `run()` 加幂等保护，避免多进程重复跑 |
| **不做的** | 不改 `ProbeRunner`（106 项 native 探针），不碰 `check-probe-ids` golden |

### 9.3 取结果命令（Gaia 场景）

```powershell
# 跑完（用户在 Gaia 里点图标）后：
adb logcat -d -s PROBE_JL | Select-String 'R\|' | ForEach-Object { ($_.Line -split 'R\| ',2)[1] }
# 或取逐行版：
adb logcat -d -s PROBE_JL | Select-String '=' | ForEach-Object { ($_.Line -split 'PROBE_JL: ',2)[1] }
```

### 9.4 骨架（规则 25 第②步，本轮）

```java
public final class JavaLayerChecks {
    public static final String TAG = "PROBE_JL";
    public static void run(Context ctx) { /* TODO(9.2): 采集 + 三通道输出 */ }
}
```
+ `ProbeApplication.onCreate()` 加一行调用（零行为变化：run 体为空）。
+ Activity 的搬迁留到下一批（避免同批改两个文件）。
