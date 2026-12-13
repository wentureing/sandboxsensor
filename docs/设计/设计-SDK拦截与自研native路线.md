# 设计：拦截 SDK 本身 vs 自研 native 路线（2026-12-13）

> 触发：用户提出两条思路 ——
> ①「能否深入拦截 SDK 本身，让功能对服务器正常，但本地被架空」；
> ②「自研 native 路线有什么好处，调研开源项目与更深入更自由的自研路线」。
> 关联：`../架构/架构-设备指纹检测面与容器对抗面.md`、`../输出/调研/调研-20261213-Gaia容器技术与deepseek差异.md`。

---

## 一、思路①：拦截 SDK 本身

### 1.1 先把目标说清（三种"架空"，代价差一个量级）

| 目标 | 做法 | 可行性 | 风险 |
| --- | --- | --- | --- |
| **A. 只架空"会崩的那一步"** | 精准 hook 崩溃点/其前置初始化，让初始化通过，后续采集与上报**照常真实** | ✅ **高** | 低（不改变 SDK 语义） |
| **B. 架空采集、保留上报** | 本地不采真实数据，但按正常频率上报"合理"数据 | ⚠️ 中 | 高（要复刻上报协议；数据不自洽反而更容易被服务端识别） |
| **C. 整个 SDK 空转** | 入口直接 return | ❌ 低 | **极高**：服务端看到"这个 app 从不上报 APM"本身就是异常信号 |

> 用户说的"功能对服务器正常"⇒ 只有 **A** 同时满足"app 不崩"与"服务端看不出异常"。
> B/C 都需要伪造上报内容，等于把"端侧检测"换成了"服务端检测"，风险不降反升。

**结论：方向应该是 A —— 精准拦截崩溃链路，而不是架空 SDK。**

### 1.2 A 方案的三条技术路径

| 路径 | 手法 | 优点 | 缺点 |
| --- | --- | --- | --- |
| **J1 Java 层替换** | 用自定义 ClassLoader / 反射替换 SDK 的入口类或静态字段（`ApmPlus.init` / `MonitorContentProvider.onCreate`） | 不解 native、调试容易、可回退 | **混淆名版本相关**（`oz6` 下一版就变）；SDK 可能自检 |
| **J2 Java 层 hook** | 动态代理 / 替换方法的 `ArtMethod` 入口 | 能拦内部方法（不止入口） | Hidden API 限制；每版本适配 |
| **N1 native inline hook** | 对 `libapminsighta.so` 的 JNI 导出（`Java_*`）或关键内部函数做 inline hook | 不依赖 Java 混淆名，按**符号/JNI 名**定位，稳定得多 | 需要成熟 inline hook 引擎；库被 patch 后可能与自校验冲突 |

**关键判断**：J1/J2 依赖混淆名（`oz6.H0` 这类），**版本一升就失效**；
N1 依赖 **JNI 导出名或字符串锚点**，稳定性高一个量级 —— 这也是 [Frida 绕过 `libmsaoaidsec.so` 检测](https://bbs.kanxue.com/thread-289359.htm) 的实战手法：
用 `android_dlopen_ext` 做锚点、按"读 `ro.build.version.sdk`"判断处于 `init_proc` 早期，再拿基址 hook。

### 1.3 但对 deepseek 这个具体案例，**先别急着 hook**

`oz6.s` 是 **static 字段为 null**，说明"某个初始化没跑完"。真正的因果链有两层：

```text
（假设 H1）我们 patch 了 libapminsighta.so → SDK native 初始化失败 → Java 侧 static 未赋值 → NPE
（假设 H2）容器缺某个环境（androidId/权限/…）→ SDK 初始化提前 return → 同样 NPE
```

**H1 可以用一次实验证伪**（给该库加 patch 排除，见调研文档 §4.2）。
在 H1 未被排除前就上 hook，等于**给症状吃药**：如果是 H1，hook 只是掩盖了我们自己的 bug。

> 因此路线建议：**先做 H1 实验（1 次构建）→ 再决定要不要 N1**。
> 如果 H1 成立，根因在"我们不该 patch 它"，修法是 `classify_lib` 加 denylist（顺带解决一整类问题）。

### 1.4 如果确实要做 N1（给将来留设计）

| 要素 | 设计 |
| --- | --- |
| 定位方式 | **JNI 导出名优先**（`Java_com_bytedance_apm_*`），其次字符串锚点（如 `"APM-CPU"`）—— 不用混淆类名 |
| Hook 引擎 | 成熟库：**ShadowHook（字节）/ ByteHook（字节）/ bhookie** 或 Dobby —— 不要自研 inline hook |
| 作用域 | **只对目标包生效**（按 `g_spoofed_package_name` 判），不影响其它 guest |
| 失败姿态 | hook 失败 → **不阻断启动**，只记日志（与现有 `Try/catch` 风格一致） |
| 开关 | `debug.nextvm.sdkHook.<pkg>=1`，默认关 |
| 日志 | `S identity api=sdk-hook sdk=apmplus target=… result=ok/skip/fail` |

---

## 二、思路②：自研 native 路线

### 2.1 为什么商业产品（Gaia / 多开类）都选自研 native

| # | 好处 | 说明 |
| --- | --- | --- |
| 1 | **不受框架抽象限制** | VirtualApp 的 `VirtualCore`/`VAInstrumentation` 模型固定，想改 Binder 语义或进程模型要穿透整个框架 |
| 2 | **能处理"硬点"** | Binder、UID、native 文件路径这些 **Java 层骗不过**的（[NestSpace 的分层文档](https://github.com/chuccp/NestSpace/blob/v1.0.2/docs/android-virtual-space-agent-mcp.md) 明确：Java 层虚拟化"不需要 native hook、调试容易"，但"Binder/UID/native 层骗不过，每个 Android 版本都要适配"） |
| 3 | **hook 面可控** | 自己决定 patch 哪些符号、过滤哪些库（我们已有 6 类 skip 计数） |
| 4 | **性能可控** | 遍历/缓存/降频策略自己定（我们做过 `patch-pass-debounce`、`sync_patch=10`） |
| 5 | **反检测自由** | maps 过滤、`dlpi_name` 改名、库名伪装，都只能在 native 层做 |
| 6 | **不依赖 root** | 这是与 Magisk/LSPosed 路线的**根本区别**，也是唯一可分发的形态 |

**代价（我们已经付过的学费）**：

| 坑 | 记录 |
| --- | --- |
| bionic 内部结构随版本变 | `d_ptr` 未重定位导致崩溃（`记录-20261130-A-B双路线真机对照.md`） |
| GOT patch 的副作用 | 图形栈 abort（`libGLES/libEGL/libvulkan` 必须 skip） |
| 库过滤规则复杂 | `skipped_self/system/self_host/graphics/syslib` 五类计数 |
| 遍历成本 | `dl_iterate_phdr` 8000+ 库，全量一次几百 µs，必须做增量/延迟 |
| 反检测的两难 | 改了 maps 又要保证一致性（`dlpi_adds` 与条数） |

### 2.2 开源项目清单（按可借鉴度）

| 项目 | 路线 | 可借鉴点 | 局限 |
| --- | --- | --- | --- |
| **[NestSpace / virtual-space-agent](https://github.com/chuccp/NestSpace/blob/v1.0.2/docs/android-virtual-space-agent-mcp.md)** | Java 层为主 + native 补硬点 | **分层设计文档**（哪些用 Java、哪些必须 native） | 偏 Agent/自动化场景 |
| **[VirtualApp](https://github.com/asLody/VirtualApp)**（商业版） | 自研 native + Java 框架 | 商业版更新日志显示它在**反复调 maps**（按行处理避免 bad alloc）；组件 stub 命名体系 | 开源版停更；商业版不开源 |
| **VirtualXposed** | 基于 VirtualApp + epic | 说明"虚拟容器 + Xposed"的组合边界 | [学术评测](https://www.research.unipd.it//retrieve/handle/11577/3560230/1323387/1-s2.0-S0167404825003049-main.pdf)：**epic 只支持到 Android 10**；native hook 需**设备特定偏移**，可移植性差 |
| **[LSPosed / Zygisk](https://github.com/gmh5225/awesome-game-security)**（与 Shamiko） | zygote 注入 | **注入时机**（比应用启动更早）；maps/包名隐藏手法 | **需要 root/改 ROM**，不可分发 |
| **ShadowHook / ByteHook / bhookie** | inline hook 库 | 若要做 N1，直接用它 | 只解决 hook 本身，不解决"该不该 hook" |
| **[Device Faker（Rust Zygisk）](https://blog.gitcode.com/51eb06066f7d3a46bf406b6b05598e55.html)** | Zygisk + COW 属性区 | **`__system_property_get` 伪造**（native 直读属性区） | 需 root |
| **[DeviceSpoofLab-Hooks](https://github.com/yubunus/DeviceSpoofLab-Hooks)** | Xposed/LSPosed | **Build 必须在 boot 极早期伪造**，否则 Cronet 会 SIGTRAP | 需 root |

### 2.3 "更深入更自由"的路线谱（L1→L7）

| 层 | 方案 | 自由度 | 门槛 | 可分发 | 对我们 |
| --- | --- | --- | --- | --- | --- |
| **L1** | Java 层虚拟化（代理/反射） | 低 | 低 | ✅ | 已用（Binder 代理） |
| **L2** | inline hook（ShadowHook 等） | 中 | 中 | ✅ | 可用于 SDK 拦截（N1） |
| **L3** | **GOT/PLT patch + syscall hook + seccomp**（**我们的现状**） | 中高 | 中高 | ✅ | 现役 |
| **L4** | **zygote 注入**（Zygisk/LSPosed 方式） | 高 | **需 root** | ❌ | 不可分发 |
| **L5** | **namespaces**（mount/PID/net；LXC、Magisk DenyList） | **高（视图隔离）** | **需 root/特权** | ❌ | 能一次性解决 maps/路径可见性，但不可分发 |
| **L6** | **[pKVM / AVF](https://source.android.com/docs/core/virtualization/security)**（Android 13+ 硬件虚拟化） | **最高隔离** | 需硬件 + 系统支持；**pVM 不能捆绑自己的内核**，`neverallow execmem`/W^X 会限制 hook | ❌ | 对"应用级多开"是杀鸡用牛刀 |
| **L7** | 改 ROM / 平台签名 | 最高（能拿 `READ_PRIVILEGED_PHONE_STATE`） | 需自建 ROM | ❌ | 违背"普通 app 分发"定位 |

**关键结论**：
- **L4 以上都要求 root / 特权 / 改 ROM** ⇒ 与"应用级、免 root、可分发"的定位冲突
- **L3 已经是我们能到达的自由度上限**；再往上不是"技术更强"，而是"换分发形态"
- 所以"更自由"的正确理解是：**在 L3 内部把面做细**（库过滤、符号选择、maps/dlpi 一致性），而不是换层

---

## 三、技术社区补充调研（2026-12-13 第二轮）

### 5.1 ⭐ 火山 APMPlus 官方合规文档：它确实读 IMEI/IMSI

[APMPlus SDK 合规指引（官方）](https://docs.volcengine.com/docs/apmplus/sdk-compliance-guidelines) 明确列出采集项：

| 采集字段 | 用途 | 采集方式 |
| --- | --- | --- |
| **Read phone status（device IMSI/IMEI number）** | **用于生成设备唯一标识 Device_ID，统计设备数** | 系统 API |
| 设备型号 | 多维分析与筛选 | `Build` |

同时还给了「替代方案（Alternative solution）」一列 —— 说明**它有降级路径**。

**这对 deepseek 崩溃排查价值极大**：

| 推论 | 依据 |
| --- | --- |
| APMPlus 的 `Device_ID` **首选 IMEI/IMSI** | 官方文档 |
| 但 Android 10+ 真机也拿不到（我们实测） | `记录-20261213-设备身份真机可得性实测.md` |
| ⇒ 它**必然有 fallback**（androidId / 随机 UUID / 文件持久化） | 官方文档的"替代方案"列 |
| ⇒ **我们的容器可能让这个 fallback 崩**（`oz6.s` static 为 null = 初始化链断） | `oz6.H0` NPE |

⇒ 这**削弱了"设备身份缺失"假设**（真机也缺，它照样在 Gaia 里跑起来了），
**强化了"我们的 patch / 环境让它 fallback 崩"假设** —— 与 H1（patch 副作用）同向。

### 5.2 看雪：应用虚拟化的分层 hook 表

[《android 端手机虚拟机实现过程》](https://bbs.kanxue.com/thread-286534.htm) 给出与我们同构的分层：

| 层 | hook 目标 |
| --- | --- |
| Java | APP 与系统交互的请求修改（Instrumentation / mH / ApplicationPackageManager / ContextImpl） |
| **JNI Native** | `open`/`fopen`/`access` → **hook libc**；`libart.so` 调用 → **hook libart**；`dlsym` 取地址 → **hook linker** |

**印证**：我们的 `patch syms` 列表（`open/access/fopen/dlopen/dlsym 相关`）与业界做法一致，方向没错。

### 5.3 SDC 2019《Android 容器和虚拟化》：IO 重定向痕迹是**最难抹的**

[知乎议题回顾](https://zhuanlan.zhihu.com/p/75188978)：VA 的三个核心技术点里，**IO 重定向**排第一，并指出
「反 VA、反容器的痕迹也会发生变化，**除了开始的 IO 重定向的痕迹现在还没抹掉**」。

⇒ 对我们的启示：**路径重定向是我们最大的长期暴露面**，比 maps 更难处理。
这解释了为什么我们的 `v142-redirect`、`path_spoof` 要做得那么细（22 条规则）。

### 5.4 学术综述：已有"虚拟化框架关键指纹特征"的系统梳理

[《Android 多开应用安全研究综述》（武汉大学学报 2025, 71(2):146-158）](https://xblx.whu.edu.cn/zh/article/doi/10.14188/j.1671-8836.2023.0261/)：
> 「梳理了**虚拟化框架的关键指纹特征**，总结了现有攻击手段及防御策略」

这是目前最系统的对抗面清单，**建议我们后续按它逐项对照**（论文本身需订阅，可先按摘要的维度自查）：
运行时数据结构字段、动态加载检测（是否加载恶意 apk）、API 调用差异、路径重定向痕迹。

### 5.5 字节系 SDK 逆向：`SensitiveLoader` 专收"最敏感一批"

[某 AI APP 逆向分析](http://mp.weixin.qq.com/s?__biz=MzY4ODI4MzQwNQ==&mid=2247483962&idx=1&sn=cfd61d4a4869d7375f03e31f4ff42350)：
字节系 SDK 有专门的 `SensitiveLoader` 收 **MAC / 序列号 / SIM**，并明确：
> Android 6+ 没有定位/网络权限时，`getMacAddress()` **固定返回 `02:00:00:00:00:00`**

⇒ 与我们的实测完全一致（`记录-20261213` 里 wifi.mac 需要 `ACCESS_WIFI_STATE`，且系统会给常量）。
⇒ **不要伪造 MAC**：真机就是常量，给个"像真的" MAC 反而异常。

### 5.6 更"自由"的另一条路：Work Profile（Shelter / Island）

[腾讯云三路线对比](https://cloud.tencent.com.cn/developer/article/2781671)、[四款方案深度解析](https://cloud.tencent.com.cn/developer/article/2807709)、[阿里云技术观察](https://developer.aliyun.com/article/1797985)：

| 路线 | 代表 | 隔离基础 | 需要 root/特权 | 能同包多实例 |
| --- | --- | --- | --- | --- |
| **Work Profile** | **Shelter / Island** | **Android 原生 Managed Profile**（独立 UID 空间/数据目录） | ❌ 需 **Device Owner**（一次性 provisioning） | ❌ 同包一个 profile 一份 |
| 克隆重打包 | App Cloner | 改包名重签名，系统视为两个 app | ❌ | ✅ |
| **容器虚拟化** | 斗转多开 / **Gaia** / **我们** | 自建 Framework 虚拟层 + native hook | ❌ | ✅ |

**关键判断**：
- Work Profile 的隔离**来自系统**，最干净、几乎无法被检测（因为真的是两个用户空间）—— 但**做不到"应用内多开"**，也拿不到 IMEI（同一个系统限制）
- 克隆重打包：改包名会被签名校验/服务端识别（`applicationId` 变了）
- ⇒ **容器虚拟化是唯一同时满足"应用内多开 + 免 root + 同包多实例"的路线**，代价就是必须自己对抗检测

### 5.7 NestSpace 的风险清单（可直接抄）

[chuccp/NestSpace 的 virtual-space-agent 文档](https://github.com/chuccp/NestSpace/blob/v1.0.2/docs/android-virtual-space-agent-mcp.md) 列了与我们一样的硬点：

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| **Android 9+ hidden API** 可能阻断 `Activity.attach` / `AssetManager.addAssetPath` | 启动崩溃 | 接 `HiddenApiBypass`（✅ 我们已用 `hiddenapibypass`） |
| Hidden API 变化 | hook 失效、启动崩溃 | 版本适配层 + 固定测试矩阵 |
| **虚拟 app 从宿主后台启动会被拦** | 启不来 | 需前台服务/通知/用户操作触发 |

---

## 四、两条思路的合并建议（务实版）

| 序 | 动作 | 依据 |
| --- | --- | --- |
| **1** | **先做 H1 实验**：给 `libapminsighta.so` 加 patch 排除，看 deepseek 是否不崩 | 唯一能区分"我们的 patch 副作用"与"环境缺失"的手段；一次构建 |
| **2** | 若 H1 成立 → **`classify_lib` 加 app 库 denylist**（属性可配） | 这是"不该 patch 别人的 native 库"的一般化修法，能预防一整类问题 |
| **3** | 若 H1 不成立 → 回到环境方向（`android_id` 接线、权限代理） | 见 `设计-设备身份API接线骨架.md` |
| **4** | **暂不做 SDK 拦截（A 方案）** | 它是"症状药"；且在混淆名上 hook 不稳定 |
| **5** | 若将来确需 N1：用 **ShadowHook/ByteHook + JNI 导出名定位**，只对目标包、默认关、失败不阻断 | 见 §1.4 |

---

## 五、需要你决定

| # | 问题 | 我的建议 |
| --- | --- | --- |
| 1 | 先做 H1 实验（改 `classify_lib` 加排除 → 构建 → 跑 deepseek）？ | ✅ 建议立刻做，成本 1 次构建 |
| 2 | "拦截 SDK"是否只停留在"精准拦崩溃链路"，不做"架空采集"？ | ✅ 是。B/C 方案会把端侧风险转成服务端风险 |
| 3 | 若要 N1，选哪个 inline hook 库？ | ShadowHook（字节，维护活跃）或 ByteHook；**不自研** |
| 4 | 是否接受"L4 以上不可分发"这个定位约束？ | ✅ 这是项目能叫"应用级容器"的前提 |
