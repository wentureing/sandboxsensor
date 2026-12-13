# 设计：Java 层 hook 的隐蔽性从何而来、对什么无效（2026-12-13）

> 起因：我在盘点里写了一句「Java 层改返回值、零 native 痕迹」，用户追问：
> **为什么 Java 层 hook 更隐蔽？对什么没有效果？**
> 本文把这两问拆开回答，并**修正**我之前把"Java 层 hook"当成一类的说法 —— 它其实是三种，隐蔽性差很多。

---

## 一、先纠一个错：Java 层 hook 有三种，隐蔽性天差地别

| 变体 | 手段 | 栈帧 | 类身份 | 隐蔽性 |
| --- | --- | --- | --- | --- |
| **J1 动态代理** | `Proxy.newProxyInstance` 包接口 | ❌ **多一帧** `$Proxy12.xxx` + `InvocationHandler.invoke` | 调用方拿到的是 `$Proxy12` 而非原实现类 | ⚠️ **一般**（栈检查能看见） |
| **J2 ArtMethod 替换** | 改 `ArtMethod.entry_point_from_quick_compiled_code_`（lsplant 路线） | ✅ **完全不变** | ✅ 同一个类、同一个 `Class` 对象 | ✅ **最高** |
| **J3 改静态字段/反射** | 反射改 `Build.MODEL` 之类 | ✅ 不变 | ✅ 不变 | ✅ 高（但影响全局） |

**⇒ 我之前说的"Java 层零痕迹"，准确说法应该是**：
- **J2（ArtMethod 替换）**：确实接近零痕迹（前提见 §三 的实现限制）
- **J1（我们 Binder 代理族用的就是它）**：**不是零痕迹** —— 栈里会出现 `$Proxy` 帧、`getClass()` 返回代理类

这一点很重要：我们的 `IPackageManager`/`IActivityManager` 代理是 **J1**，
如果某个 SDK 对"系统服务调用"做栈检查，它会看到 `com.sun.proxy.$Proxy12`（或 ART 下的 `$Proxy` 生成类）。
实践中这类检查很少（系统服务调用无处不在，噪音太大），但**风险不是零**。

---

## 二、为什么（J2 式）Java hook 更隐蔽 —— 五条机制

对着上一轮的 N1–N6 自检形态逐条比：

| 自检形态 | native GOT patch | **J2 ArtMethod 替换** | 为什么 |
| --- | --- | --- | --- |
| **N1** 读自己 dex/so 算 hash | ✅ 过（我们没改文件） | ✅ 过 | 都改运行时不改文件 |
| **N2** 读 maps 拿 base 地址 | ⚠️ 我们的 `.so` 在 maps 里 | ✅ **过** | Java hook 不引入新映射，maps 里没多出来的库 |
| **N3** 读自己 **`.text`** 比对 CRC | ✅ 过（GOT 是数据段） | ✅ **过** | `ArtMethod` 是**运行时结构**，不在 `.text`、不在 oat 的编译代码里 |
| **N4** 读 **GOT 槽** / `dladdr` 看槽指向谁 | ❌ **会被发现**（槽指向 `libnextvm*.so`） | ✅ **过** | Java hook 不碰 GOT |
| **N5** 看段权限异常 | ⚠️ patch 时临时 `mprotect(RW)` | ✅ 过 | J2 改的是堆上的 `ArtMethod` 结构体，不需要改页权限 |
| **N6** 校验 APK 签名 | ✅ 过 | ✅ 过 | 都不改 APK |

### 2.1 机制根源：`ArtMethod` 是运行时结构，不是字节码

```text
客体的两层"真相"：
  ① dex 里的字节码         ← 静态，文件里
  ② ArtMethod 结构体       ← 运行时，堆上（含 entry_point_from_quick_compiled_code_）
  ③ JIT/AOT 编译出的机器码  ← 运行时，在 .text / oat 里

J2 只改 ② 的一个字段（入口指针）
  ⇒ ① 不变（dex hash 一致）
  ⇒ ③ 不变（.text CRC 一致）
  ⇒ 栈帧仍显示 com.bytedance.apm.ApmPlus.init（帧信息来自 ArtMethod 的 declaring class + dex cache）
  ⇒ getClass() / getClassLoader() / Class.forName 全部一致
```

**对比 GOT patch**：
```text
GOT patch 改 ④ .got.plt 里的指针 → 指向 libnextvm.so
  ⇒ dladdr(槽值) 立刻报"这个函数属于 libnextvm.so"  ← N4 一击必中
  ⇒ 我们的 .so 还得出现在 maps 里（N2）
```

### 2.2 唯一能发现 J2 的方式

| 方式 | 难度 | 现实性 |
| --- | --- | --- |
| **native 读 `ArtMethod*` 的 `entry_point` 字段**，与"预期值"比较 | 高（要拿到 `ArtMethod*`、知道结构体偏移） | 极少见 |
| 读 `ArtMethod` 的 `access_flags_`（我们可能设 `kAccNative` 或用 trampoline） | 高 | 极少见 |
| 检查 `entry_point` 是否落在任何已知 oat/dex 的地址区间内 | 中（要枚举 oat 区间） | 理论可行，未见实战 |

⇒ 这就是"更隐蔽"的准确含义：**不是"不可能发现"，而是"要发现必须下沉到 ART 内部结构"**，
而绝大多数 SDK 的检测预算是"读 API + 读文件 + 读 maps"，不会去解 `ArtMethod`。

---

## 三、J2 的实现限制（隐蔽的代价，必须知道）

| 限制 | 说明 | 应对 |
| --- | --- | --- |
| **AOT/JIT 已编译的调用点** | [Android-Easy-HOOK 文档](https://github.com/xiaobai-Lethe/Android-Easy-HOOK/blob/master/docs/art-hook.md) 明确："ART 上的 Java 方法可能解释执行，也可能已被 JIT/AOT 编译，**改写入口地址既不稳定也覆盖不全**" | lsplant 会做 `Deoptimize`（让调用回到解释器）/ 或在 `quick entry` 层替换 |
| **内联（inlining）** | 若目标方法已被内联进调用方，改它的 `ArtMethod` 对**那个**调用点无效 | 需 deopt 触发重新编译；或改调用方 |
| **对 `static` / `final` 方法** | 都是 `ArtMethod`，能改；但 `final` 的内联更积极 | 同上 |
| **新线程/新进程** | hook 装在本进程，**新 fork 的进程要重新装** | 在 `bindApplication` 阶段统一装（我们已有这个时机） |
| **需要 hidden API** | 拿 `ArtMethod` 指针要走 hidden API | ✅ 我们已用 `hiddenapibypass` |
| **每版本适配** | ART 内部结构随 Android 版本变 | lsplant 已处理主流版本；升级要验 |

---

## 四、Java 层 hook 对什么**没有效果**（12 条清单）

分两类：**原理无效**（永远做不到）与**实现限制**（能做但要注意）。

### 4.1 原理无效（换什么方案都做不到）

| # | 场景 | 为什么无效 |
| --- | --- | --- |
| **X1** | **guest 的 native 代码自己做检测**（`libapminsighta.so` 内部） | Java hook 只能拦"Java 方法被调用"，native 内部的逻辑不经过 Java |
| **X2** | **JNI 链**（Java → native → 检测） | 只能拦 Java 侧入口；native 里做了什么看不到 |
| **X3** | **文件/路径访问** | guest `new File(...)` 最终走 `openat`，**必须 native 拦** —— 这就是路径重定向无法上移到 Java 的原因 |
| **X4** | **读 `/proc`**（maps/status/cgroup） | 由 libc 读，Java 无介入点 |
| **X5** | **native 读系统属性**（`__system_property_get` 直读 `/dev/__properties__`） | 不经过 Java |
| **X6** | **其他进程**（system_server、别的 app） | hook 只在本进程 |
| **X7** | **Binder 服务端实现** | 我们代理的是**客户端**发起的调用；system_server 里的真实行为拦不到 |
| **X8** | **服务端判定** | 数据上报后由服务器算，本地 hook 无用（见 `设计-检测拦截的过程与结果.md` §一） |
| **X9** | **加固壳的 native 自检** | 在 native 层做完整性校验 |
| **X10** | **内核/硬件层检测**（TEE、传感器原始数据、KernelSU 之类） | 用户态 Java 完全够不到 |

### 4.2 实现限制（能做，但要处理）

| # | 场景 | 限制 | 应对 |
| --- | --- | --- | --- |
| **X11** | AOT/JIT 内联的调用点 | 改 `ArtMethod` 对已内联的调用无效 | deopt / 在 quick entry 层替换 |
| **X12** | 被反射调用的方法（`Method.invoke`） | ArtMethod 替换仍生效 ✓，但若 SDK 缓存了 `Method` 对象并走 `MethodHandle` 快速路径 | 需验证；必要时同时 hook `Method.invoke` |

### 4.3 对我们最相关的三条

| 场景 | 结论 |
| --- | --- |
| **路径/maps 过滤** | ❌ **必须在 native**（X3/X4）—— 这不是"我们没做好"，是物理边界 |
| **APMPlus 的 native 库（`libapminsighta.so`）** | ❌ Java hook 无效（X1）—— 只能靠"不 patch 它"（H1 实验）或 native 层处理 |
| **deepseek 的 APM 上报** | ❌ 服务端判定（X8）—— 只能让数据源自洽 |

---

## 五、修正后的"分层优先"原则

之前写"Java 层优先于 native"，现在要加限定：

| 能力性质 | 应该放哪层 | 说明 |
| --- | --- | --- |
| **改变"Java API 返回值"**（包信息/权限/Settings/设备标识） | **Java（J2 ArtMethod 优先，J1 代理次之）** | 零 GOT/.text 痕迹 |
| **改变"guest 看到的文件/路径"** | **native**（无法上移，X3） | GOT patch，接受 N4 风险 |
| **改变"/proc 内容"** | **native**（X4） | 同上 |
| **改变"sdk 的 Java 逻辑"** | **Java J2**（ArtMethod 替换） | 比 J1 隐蔽得多 |
| **改变"sdk 的 native 逻辑"** | native（inline hook）→ **但会触发 N3** | 两难，见 §六 |

### 5.1 一个必须承认的两难

```text
要拦 SDK 的 native 检测（X1）
  → 必须 inline hook（改 .text）
    → 触发 N3（CRC 比对）
      → 只能再 hook CRC 校验（拦①喂干净数据）
        → 又要定位校验函数（成本高、版本相关）
```

**⇒ 结论**：对"SDK 的 native 自检"，没有便宜的解法。
这也是为什么 H1 实验（**不 patch 它**）比"patch 完再对抗它的自检"更值得先做。

---

## 六、一句话回答

| 问题 | 答案 |
| --- | --- |
| **为什么 Java 层更隐蔽** | 因为 **J2 改的是堆上的 `ArtMethod` 结构体** —— dex 字节码、`.text` 机器码、GOT 槽、maps、页权限**全都不动**；要发现必须下沉到 ART 内部结构（N1–N6 全部免疫）。**但 J1（动态代理）不算隐蔽**，栈里有多余帧 |
| **对什么无效** | 原理无效 10 条：native 自检、JNI 链、文件/路径、`/proc`、系统属性、跨进程、Binder 服务端、服务端判定、加固壳自检、内核/硬件。实现限制 2 条：AOT 内联、反射/`MethodHandle` 快速路径 |
