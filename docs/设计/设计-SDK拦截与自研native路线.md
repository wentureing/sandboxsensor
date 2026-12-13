# 设计：SDK 拦截路线与自研 native 边界（2026-12-13，合并版）

> **本文合并了 4 篇同主题文档**（原文档已归档到 `../archive/已并入-20261213/`）：
> `设计-运行时自研与夺权路线评估.md`、`设计-影子系统不被发现的条件.md`、
> `设计-Java层hook的隐蔽性与无效面.md`、（本主题原篇 `设计-SDK拦截与自研native路线.md`）。
> 姊妹篇：`设计-检测拦截的过程与结果.md`（过程/结果拦截矩阵 + N1–N6 自检 + N3/N4 调研）。
> 关联：`../架构/架构-设备指纹检测面与容器对抗面.md`（对手怎么查）、`../现状/质量/现状-对抗能力逐层盘点-20261213.md`（我们做到哪）。

---

## 一、结论总表

| # | 结论 | 依据 |
| --- | --- | --- |
| 1 | **不要自研 Android 运行时 / DEX 解释器（D3）** | 同作者 `chuccp/android-vm`：33 万行（Java 24.8 万 + C++ 8.3 万），商业 App 业务页仍跑不通；作者自述「做了 2 个星期…一个市面上的商业 App 都没法运行」 |
| 2 | **"夺走控制权"的最优形态是 ArtMethod 替换（S1），不是换类** | 类/CL/栈结构全不变，无需复刻 API；换类要"签名完全兼容"（JLS §13.4） |
| 3 | **影子 ClassLoader 做不到"不被发现"** | 转发必留双帧 + `Class.forName` 双类身份，结构上无法消除 |
| 4 | **J2（ArtMethod 替换）比 J1（动态代理）隐蔽得多** | J2 改堆上 `ArtMethod` 字段：dex/`.text`/GOT/maps/页权限全不动；J1 栈里多 `$Proxy` 帧 |
| 5 | **"改结果"只对结论型有效；证据型（APMPlus）无效** | APMPlus 合规文档列的是 `device IMSI/IMEI`、设备型号等**原始字段** |
| 6 | **N3（读自己 `.text`）我们天然免疫；N4（`dladdr` 看 GOT）是原理边界** | 我们用 GOT patch 而非 inline hook ⇒ `.text` 一个字节没动 |
| 7 | **L4 以上（Zygisk/namespaces/pKVM）都要求 root/特权/改 ROM** | 与"应用级、可分发"定位冲突 |

---

## 二、自研 native 路线：好处与实证代价

### 2.1 为什么商业产品（Gaia / 多开类）都选自研 native

| # | 好处 |
| --- | --- |
| 1 | 不受框架抽象限制（VirtualApp 的 `VirtualCore` 模型固定，改 Binder 语义要穿透整个框架） |
| 2 | 能处理"硬点"（Binder、UID、native 路径）—— Java 层骗不过 |
| 3 | hook 面可控（自己决定 patch 哪些符号、过滤哪些库） |
| 4 | 性能可控（遍历/缓存/降频自己定） |
| 5 | 反检测自由（maps 过滤、`dlpi_name` 改名只能 native 做） |
| 6 | **不依赖 root** —— 与 Magisk/LSPosed 路线的根本区别 |

**我们已付的学费**：bionic `d_ptr` 未重定位崩溃、GOT patch 污染图形栈（必须 skip `libGLES/libEGL/libvulkan`）、
库过滤 5 类计数、`dl_iterate_phdr` 遍历 8000+ 库的成本、maps 改完还要保一致性。

### 2.2 自研运行时（D3）的实证

| 项 | 数据 |
| --- | --- |
| 项目 | `chuccp/android-vm`（全自研 `libdexvm.so`：自写 DEX 解析/类链接/解释器/JNI/GC，不编译 ART） |
| 规模 | **Java 1 911 文件 ≈ 24.8 万行 + C/C++ 142 文件 ≈ 8.3 万行** |
| 已验证 | 加固壳解密 → 动态加载 → 生命周期 → 首帧 → **HWUI 物化真控件** → 交互回灌 |
| 未完成 | **商业加固 App 的业务页面** |
| 作者结论 | 「做了 2 个星期…**一个市面上的商业 App 都没法运行**…也就进个启动画面，后面的第一屏都打不开」 |
| 最贵的部分 | **不是解释器，是语义长尾**：缺类时 `javac` 静默跳过 → `NoClassDefFound`；`findViewById` 强转失败要补 `LayoutInflater.Factory2` 询问链；`ViewPager2` 要维护 `child.mParent` 不变量 |

---

## 三、"夺权"的三档（成本差两个数量级）

| 档 | 手段 | 成本 | 能控制什么 | 对加固 App |
| --- | --- | --- | --- | --- |
| **D1 类替换** | 自定义 `ClassLoader.findClass` 返回我们的同名实现 | 低 | 精确架空指定类 | ✅ 可行（不碰 dex） |
| **D2 dex 改写** | 加载前用 dexlib2 重写 | 中 | 全局方法可改 | ❌ 加固 dex 运行时才解密 |
| **D3 自研运行时** | `libdexvm.so` 那套 | 极高 | 完全控制 | ⚠️ 业务页跑不通 |

### 3.1 "签名完全兼容"是什么约束

来自 [JLS §13.4 二进制兼容](https://docs.oracle.com/javase/specs/jls/se23/jls23.pdf)：**签名是运行时的方法查找键**。

| 我们改动 | 后果 |
| --- | --- |
| 删/改被引用的方法 | `NoSuchMethodError` |
| 静态 ↔ 实例不一致 | `IncompatibleClassChangeError` |
| 可见性收紧 | `IllegalAccessError` |
| 字段缺失/类型变 | `NoSuchFieldError` |
| 类层次变了且 guest 有 `checkcast` | `ClassCastException` |

**但只对"被实际引用的成员"有要求**：只需兼容 guest 真正调用到的那几个方法/字段。

### 3.2 四种绕过（兼容要求从高到低）

| 方式 | 要求 | 限制 |
| --- | --- | --- |
| 子类覆写 | 目标方法非 `final`/`private` | 静态方法不可覆写 |
| 接口动态代理 | 只需实现同一接口 | SDK 入口多为静态方法 → 常不适用 |
| 影子 CL + 门面 | 门面兼容被调 API | **类身份陷阱**（见 §四） |
| **ArtMethod hook（S1）** | **零** | 需 hook 能力，每版本适配 |

---

## 四、影子系统为什么不可行

### 4.1 结构性死穴两个

| 死穴 | 机制 | 能否消除 |
| --- | --- | --- |
| **C1 栈里两帧同名** | `guest → 门面.init() → 真类.init()` | ❌ 门面改名即 `NoSuchMethodError`；Java/ART 没有隐藏栈帧的公开机制；JIT 内联不可控 |
| **C2 `Class.forName` 双类身份** | 同名同包两个 CL → 两个不同 `Class` 对象；真机上必相等 | ❌ 门面不转发就不是影子了 |

### 4.2 风险方向相反（关键）

| SDK 检查强度 | 影子 | ArtMethod hook |
| --- | --- | --- |
| 低（只上报） | ✅ | ✅ |
| 中（CL 类型/包名） | ✅ | ✅ |
| **中高（栈帧、`Class.forName` 自引）** | ❌ **挂** | ✅ 过 |
| **高（读自己 dex hash、比对指令、扫 maps）** | ✅ 过（没改 dex） | ⚠️ 可能挂 |

⇒ **影子怕 Java 层结构检查，ArtMethod hook 怕 native 层完整性检查**；而 native 层对抗我们已在做。

### 4.3 参数：Tomcat `WebappClassLoader` 模型（若真要做影子）

Shadow CL 的 parent 必须指向 guest CL（让 `Context`/`Build`/`View` 共享同一份），且只加载 SDK 包名下的类；
门面与影子之间只传共享类型。**限制**：SDK 若把自己的类型返回给 guest（`getInstance()`）→ `ClassCastException`。

---

## 五、Java hook 的三种形态与隐蔽性

| 变体 | 栈帧 | 类身份 | 隐蔽性 |
| --- | --- | --- | --- |
| **J1 动态代理**（Binder 代理族用的就是它） | ❌ 多 `$Proxy` 帧 + `InvocationHandler.invoke` | 调用方拿到代理类 | ⚠️ 一般 |
| **J2 ArtMethod 替换**（lsplant） | ✅ 完全不变 | ✅ 同一个 `Class` | ✅ 最高 |
| J3 改静态字段/反射 | ✅ 不变 | ✅ 不变 | ✅ 高（影响全局） |

### 5.1 J2 为什么隐蔽（对六种自检逐条免疫）

```text
Java 方法有三层"真相"：
  ① dex 字节码        ← 静态，文件里
  ② ArtMethod 结构体   ← 运行时，堆上（含 entry_point_from_quick_compiled_code_）
  ③ JIT/AOT 机器码     ← 运行时，在 .text / oat

J2 只改 ② 的一个字段
  ⇒ ① 不变（dex hash 一致）→ N1 过
  ⇒ ③ 不变（.text CRC 一致）→ N3 过
  ⇒ GOT 没碰 → N4 过
  ⇒ 不新增映射 → N2 过
  ⇒ 不改页权限 → N5 过
  ⇒ 栈帧仍显示原方法名
```

**唯一发现方式**：native 读 `ArtMethod*` 的 `entry_point` 与预期比较 —— 极少有 SDK 做到这一层。

### 5.2 J2 的实现限制

| 限制 | 应对 |
| --- | --- |
| AOT/JIT 已编译或已内联的调用点改入口不稳定 | lsplant 靠 `Deoptimize`/quick entry 处理 |
| 新 fork 的进程要重装 | 在 `bindApplication` 阶段统一装（我们已有这时机） |
| 需 hidden API | ✅ 已用 `hiddenapibypass` |
| 每版本适配 | 结构随版本变 |

### 5.3 Java hook 的 12 条无效面

**原理无效（10 条）**：
| # | 场景 |
| --- | --- |
| X1 | guest 的 native 代码自检（Java hook 只能拦方法调用） |
| X2 | JNI 链 |
| **X3** | **文件/路径访问** → 必须 native |
| **X4** | **读 `/proc`** → 必须 native |
| X5 | native 读系统属性（`__system_property_get`） |
| X6 | 其他进程 |
| X7 | Binder 服务端实现 |
| X8 | 服务端判定 |
| X9 | 加固壳 native 自检 |
| X10 | 内核/硬件（TEE、传感器原始数据） |

**实现限制（2 条）**：X11 AOT 内联；X12 反射 `MethodHandle` 快速路径。

---

## 六、引擎与注入点选择（硬约束）

| 需求 | 必须用 | 禁止 | 原因 |
| --- | --- | --- | --- |
| 改 Java 方法行为 | **ArtMethod 替换（lsplant 路线）** | **inline hook 库（ShadowHook/Dobby）** | inline hook 改 `.text` → 触发 N3（CRC 比对） |
| 改 libc 行为 | **GOT patch**（现状） | — | 不改 `.text`，N3 免疫 |
| 拦截 WebView 资源 | `getWebViewProvider()` + hook `loadUrl` | 反射扫 `WebView.declaredFields` | Android 15 上 client 在 provider 内部（W30 失败） |

> **这条约束把"选哪个 hook 引擎"从偏好变成了硬要求。**

---

## 七、四个"不能做"的边界（记录，避免反复讨论）

| 边界 | 原因 |
| --- | --- |
| 自研 Android 运行时 / DEX 解释器（D3） | 33 万行实证 + 作者结论 |
| dex 改写（D2）于加固 app | 加固 dex 运行时解密 |
| 影子 CL 且不被发现 | 栈双帧 + `Class.forName` 双类身份 |
| L4 以上隔离（Zygisk / namespaces / pKVM） | 需 root/特权/改 ROM，与"应用级可分发"冲突 |

---

## 八、工程建议

| 序 | 建议 |
| --- | --- |
| 1 | **能放在 Java 层就不要下沉到 native** —— Java 改返回值没有 GOT/`.text` 痕迹（J2 最佳） |
| 2 | 路径/`/proc` 必须 native（X3/X4），这是物理边界不是能力缺失 |
| 3 | 若要"观察 SDK 行为" → **S1 ArtMethod hook 挂内部方法**（不新增帧、不改类） |
| 4 | 若要"架空 SDK" → **D1 替换类**（一份类、结构自洽），并接受"dex 自检可能发现" |
| 5 | **先做 H1 实验**（不 patch `libapminsighta.so`），比"patch 完再对抗自检"便宜得多 |
