# 计划：SDK 行为测试靶（可持续测试对象，2026-12-13）

> 需求：用户要「找一个**没有混淆、甚至代码开源**、带 SDK 的 app，供**持续测试**」。
> 目的：验证我们"SDK 观察/拦截/影子"的能力，并量化容器的暴露面。
> 关联：`../设计/设计-影子系统不被发现的条件.md`（C1–C8 八类自检）、`../设计/设计-运行时自研与夺权路线评估.md`。

---

## 一、结论先说

| 判断 | 内容 |
| --- | --- |
| **不要只找现成 app** | 现成 app 的 SDK 检测逻辑是**黑盒**：它报错你知道，它**悄悄判定你异常却照常运行**你不知道 |
| **要自建"靶"** | 自己写一个 app + 一个 **FakeSdk**，把 C1–C8 八类检测**逐条实现并打日志** → 我们的暴露面变成**可量化数字** |
| **配一个真实开源 SDK 做对照** | **Sentry Android SDK**（开源 MIT）最适合：官方文档明确「自动采集 manufacturer/model/architecture/boot time/内存/**emulator status**」，且有 NDK native 模块 |
| **现成开源 app 作补充** | SunnyBeach（集成友盟）、ACRA 示例、F-Droid 上带 Sentry 的 app —— 用于"真实世界"回归 |

---

## 二、候选对比（现成 vs 自建）

| 候选 | 开源 | 未混淆 | 带 SDK | SDK 是否可见检测逻辑 | 能否量化暴露面 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| **自建靶 + FakeSdk**（推荐） | ✅ | ✅ | 自写 | ✅ **完全可见** | ✅ 每项打日志 | ⭐ **主对象** |
| 自建靶 + **Sentry** | ✅ | ✅ | ✅ Sentry | ✅（源码可读） | ⚠️ 部分（日志可开） | ⭐ **真实 SDK 对照** |
| **[SunnyBeach](https://github.com/anjiemo/SunnyBeach)** | ✅（Kotlin/MVVM） | ✅ | ✅ **UmengSDK**（友盟统计） | ❌（友盟闭源） | ❌ | 补充：国内 SDK 回归 |
| **[ACRA](https://github.com/ACRA/acra)** 示例 app | ✅（Apache-2.0，6.3k★） | ✅ | ✅ ACRA | ✅（开源） | ⚠️ 少 | 补充：崩溃上报链路 |
| **F-Droid 上带 Sentry 的 app** | ✅ | ✅ | ✅ | ✅ | ⚠️ | 补充：真实开源 app 样本 |
| **[OWASP MASTG CrackMes](https://vwad.owasp.org/app/mstg-crackmes/)**（UnCrackable L1–L4） | ✅ | ✅ | ❌ 无 SDK | — | ❌ | 仅用于逆向练习，**不适合** |
| deepseek（现状） | ❌ | ❌ 混淆（`oz6`） | ✅ APMPlus | ❌ | ❌ | 只能做"黑盒回归" |

> F-Droid 的[收录政策](https://f-droid.org/pl/docs/FAQ_-_App_Developers)明确：Google Analytics / Firebase / Crashlytics **禁止**，但
> 「**bugsnag, sentry, ACRA, maybe others, are FLOSS and accepted**」
> ⇒ F-Droid 上的 app = **开源 + 未混淆 + 可用 FLOSS 统计 SDK**，是"现成候选"的最佳来源。

---

## 三、推荐方案：一个 app 模块 + 两个 SDK + 三个变体

### 3.1 结构

```text
target-app/                       ← 新模块（或独立仓库 tools/target-app）
 ├─ FakeSdk/                      ← 自写"检测型 SDK"，八类自检全实现
 │    StackCheck        (C1) 遍历 stackTrace 找陌生类/重复帧
 │    ForNameCheck      (C2) Class.forName 自引一致性
 │    ClCheck           (C3/C4) getClassLoader 类型与一致性
 │    DexIntegrityCheck (C7) 读自己 dex 校验 hash
 │    CodeCheck         (C8) 比对方法入口指令首字节
 │    MapsCheck         (L5) 读 /proc/self/maps 找特征库名
 │    BuildCheck        (L2) Build.* 与 ro.* 一致性（可选）
 │    PermCheck         (A4) checkSelfPermission 与 API 返回值形态一致性
 └─ app/                          ← 三个 productFlavor
      cleanRes   → 不集成任何 SDK（基线）
      sentryRes  → 集成 Sentry（真实开源 SDK 对照）
      fakeRes    → 集成 FakeSdk（暴露面量化）
```

### 3.2 FakeSdk 的输出格式（关键：可机读）

```text
S sdkcheck item=C1-stack verdict=ok|suspicious detail="ApmPlus.init x2"
S sdkcheck item=C2-forname verdict=ok|suspicious detail="two Class objects"
S sdkcheck item=C3-cl-type verdict=ok|suspicious detail="DexClassLoader"
S sdkcheck item=C7-dex-hash verdict=ok|suspicious detail="hash mismatch"
S sdkcheck item=C8-code verdict=ok|suspicious detail="entry=0x... not in dex map"
S sdkcheck item=L5-maps verdict=ok|suspicious detail="hit: nextvm"
S sdkcheck summary total=8 ok=6 suspicious=2
```

- 走 `DiagnosticsHolder.stage("sdkcheck", …)` → 落到 `files/checks.log`
- 每条检测**独立 try/catch**（与探针风格一致）
- 只在宿主直接跑时也写文件（与 `ProbeIdentityActivity` 同样机制）

### 3.3 为什么"自写检测 SDK"比"现成 SDK"更有价值

| 维度 | 现成 SDK（APMPlus/Sentry） | 自写 FakeSdk |
| --- | --- | --- |
| 能否知道它查了什么 | ❌ 只能猜 | ✅ **就是源码** |
| 能否单独开关某一项 | ❌ | ✅（`--ei checks 1,2,7`） |
| 能否构造"必然被抓"的用例 | ❌ | ✅（对照组） |
| 能否量化"我们还剩几处暴露" | ❌ | ✅ **可算数字** |
| 能否回归（改容器后重跑） | ⚠️ 只能看崩溃与否 | ✅ 逐项 verdict 对比 |

**⇒ FakeSdk 是"体检表"，Sentry 是"真实患者"。两者都要。**

---

## 四、实施批次

### T-1：最小靶（半批）

1. 新建 `target-app` 模块（minSdk 30 / targetSdk 35，与探针一致）
2. `cleanRes` 变体：一个 Activity + 一个按钮，无 SDK
3. 编译、装宿主跑通 → **确认构建链路**

### T-2：FakeSdk 的 C1/C2/C3（首批三条，最重要）

1. 实现 `StackCheck` / `ForNameCheck` / `ClCheck`
2. 每项写 `S sdkcheck …` 到 `files/sdkcheck.log`
3. **先用它测"正常环境"**（宿主直接跑）→ 三项都应 `ok`（校准）

### T-3：接入容器，量化暴露面

1. `INSTALL` + `LAUNCH_ACTIVITY` 跑 `fakeRes`
2. 读 `sdkcheck.log` → 得到**当前容器在 C1/C2/C3 上的 verdict**
3. 这一步会直接回答"我们的容器在 Java 层结构上还剩多少暴露"

### T-4：Sentry 对照 + C7/C8 + L5

1. `sentryRes` 变体集成 Sentry（看它的 `emulator status` 判定与 device context 输出）
2. 补 `DexIntegrityCheck`（C7）、`CodeCheck`（C8）、`MapsCheck`（L5）
3. 形成完整八项体检

### T-5：回归固化

1. 把"容器内跑 FakeSdk → sdkcheck.log"纳入每批重构后的验收（替代"只能看崩不崩"）
2. 给 golden：宿主 ok=8/8，容器目标逐步逼近

---

## 五、需要注意的坑

| # | 坑 | 规避 |
| --- | --- | --- |
| 1 | 容器内 guest **默认无运行时权限** → `PermCheck` 恒 denied | 该项要区分"权限态"与"系统锁"，别混为一谈（见 `记录-20261213-设备身份真机可得性实测.md` §六） |
| 2 | FakeSdk 自己也会被容器的 native hook 影响（它调 `open`/`fopen`） | 检测逻辑尽量用**Java API**（`File`/`Settings`），避免与 native hook 混淆归因 |
| 3 | 三个变体共用包名会互相覆盖 | 用 `applicationIdSuffix`（`.clean` / `.sentry` / `.fake`），与探针 `p2` flavor 同做法 |
| 4 | Sentry 需要 DSN 才能上报 | 用**假 DSN**（它会 offline 队列、不发送），或配一个本地 mock 端点；我们只关心它**采集了什么** |
| 5 | 混淆/加固变体将来也要测 | `fakeRes` 加 `minifyEnabled` 变体，将来再考虑加固（加固需要商业壳，暂不做） |

---

## 六、与 deepseek 的关系

| 问题 | 用靶怎么答 |
| --- | --- |
| "我们的容器在 Java 层能被 SDK 发现吗" | T-3 直接给 verdict |
| "ArtMethod hook 会不会留痕" | 用 FakeSdk 的 C8 检测（方法入口/指令比对）验证 |
| "影子方案到底能不能藏" | 用 C1/C2 验证（预期 ❌） |
| "deepseek 崩是不是 SDK 检测导致" | 靶不能直接答（APMPlus 闭源），但能排除"通用 Java 层结构问题" |

⇒ 靶的价值不是替代 deepseek 排查，而是**把"容器暴露面"从猜测变成数字**，并作为**每批重构的回归门槛**。

---

## 七、需要你决定

| # | 问题 | 建议 |
| --- | --- | --- |
| 1 | 靶放**主仓库 `target-app/` 模块**还是**独立仓库**？ | 主仓库（CI 已在主仓库；且要复用 `DiagnosticsHolder` 风格不现实——它是独立 app，放主仓库当独立模块更省事） |
| 2 | 先做 T-1+T-2（最小靶 + C1/C2/C3），还是直接上 T-3（容器对照）？ | 先 T-1+T-2（校准很关键：宿主必须全 ok，否则检测本身有 bug） |
| 3 | Sentry 用**假 DSN** 还是本地 mock 端点？ | 假 DSN（只关心采集内容） |
