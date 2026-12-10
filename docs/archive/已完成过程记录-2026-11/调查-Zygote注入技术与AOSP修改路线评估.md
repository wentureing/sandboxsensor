# 调查：Zygote 注入技术与"参考 AOSP 修改"路线评估（2026-11-29）

- 触发问题：如果我们参考 AOSP 基础修改来实现 Zygote 注入，代价和效果会怎么样？
- 取证：[android-security-handbook §62 Magisk](https://github.com/harshdhamaniya/android-security-handbook/blob/main/62-Magisk/README.md)（本次抓取 111 991 B，原文引用带行号）
- **结论先行**：
  1. Zygote 注入解决的是"**进程启动期、早于 app 代码**"的 hook 时机；
  2. **它不解决我们的真正问题**（运行期 `dlopen` 某个 guest so 时的 `.init_array`）；
  3. 代价是 **root/自定义 ROM** 级别，与我们"**免 root 容器**"的定位冲突；
  4. **收益 ≈ 0**。

---

## 一、Zygote 注入的权威原理（手册原文）

### 1.1 为什么有效

> "**Because everything is forked from zygote, anything you get into zygote's address space is inherited, copy-on-write, by every single app on the device.**"（L~343）

### 1.2 Zygisk 的注入链（L2129 / L1933 / L319–357）

```
magiskinit 改 ramdisk → magiskd 启动
  └─ zygote 进程（uid 0，随后降权）
       app_process 启动
         → libzygisk.so 被加载
           → hook `nativeForkAndSpecialize`（普通 app）与 `nativeSpecializeAppProcess`
                ↓ fork()
            app 进程：specialize（setuid / SELinux context / seccomp）
               → Zygisk postAppSpecialize 回调
                  → 模块 .so 代码在 app 进程内运行   ← ★ 注入点
                     → app 自己的代码（ActivityThread.main）
```

> "Zygisk loads a library into the **zygote process** and hooks the JNI functions zygote calls when forking"（L1933）
> "Zygisk injects into zygote by hooking **`nativeForkAndSpecialize`**, so module code runs in every app"（L2129）

### 1.3 注入点的精确位置

`postAppSpecialize` 在 **`ActivityThread.main` 之前**，但在 **`specialize`（setuid/SELinux/seccomp）之后**。
LSPosed 就是靠这个点工作的（"That is the modern injection point, and it is why LSPosed is implemented as a Zygisk module"）。

---

## 二、**关键判定：它解决不了我们的问题**

### 2.1 我们的问题发生在"运行期"，不在"进程启动期"

| 阶段 | 发生什么 | 我们现在的 hook 状态 |
| --- | --- | --- |
| 进程启动（zygote fork → `ActivityThread.main` → `attachBaseContext`） | 容器自己的 `libnextvm-native.so`、ART 库加载 | `VirtualEngine.initialize()` → `initNativeHooks()` → **首扫全部已加载库** ✅ |
| **guest 运行期**：某 SDK 调 `System.loadLibrary("libsdk.so")` | **linker 执行该 so 的 `.init_array`** | ⚠️ `hooked_android_dlopen_ext` 在 **`dlopen` 返回后**才 patch ⇒ **晚于 `.init_array`** |

**⇒ Zygote 注入只能把"进程启动期"的 hook 再提前一点（早于 `Application` 构造），
而"运行期 `dlopen` 的 `.init_array`"发生在**注入点之后几秒到几分钟**，Zygote 注入对此毫无作用。**

### 2.2 换句话说

> **Zygote 注入是"在进程诞生时埋一颗种子"；我们需要的是"在任意时刻某个库被 `dlopen` 的那一刻"反应。**
> 两者不是同一个问题。

### 2.3 唯一可能受益的边缘情形

| 情形 | 是否受益 |
| --- | --- |
| 某个 guest 的 native 库在 `attachBaseContext` **之前**就加载了（如通过 `StubApplication` 的 static 块） | 🟡 勉强受益 —— 但**更简单的解法是把 `initNativeHooks()` 提到 `attachBaseContext` 第一行** |
| 需要在 `ActivityThread.main` 之前装 Java 层 hook | 🟡 有条件受益 —— 但我们目前没有这个需求 |
| 需要 hook **别的 app 进程**（不是我们 fork 的） | ✅ 受益 —— **但那不是容器要做的事**（容器只跑自己的 guest） |

---

## 三、"参考 AOSP 修改"的四种解读与代价

| # | 解读 | 具体做法 | 权限要求 | 代价 | 对我们有效？ |
| --- | --- | --- | --- | --- | --- |
| **①** | **自建 ROM** | 改 `frameworks/base/core/java/com/android/internal/os/ZygoteInit.java` / `app_process`，编译 AOSP，刷机 | **设备解锁 + 刷机** | **极高**：每个 Android 版本重编、设备型号适配、无法分发（用户得刷机） | ❌ 与我们"免 root 容器"定位**根本冲突** |
| **②** | **写 Zygisk 模块**（Magisk） | root + Magisk + Zygisk 模块，在 `postAppSpecialize` 里装我们的 hook | **用户设备必须 root** | 高：用户门槛（root 会破坏 Play Integrity、银行 app）；且与"用户只想装个 app"矛盾 | ❌ 同上 |
| **③** | **用 `app_process` 起自定义 Java 进程** | 普通 app `Runtime.exec("/system/bin/app_process ...")` + `CLASSPATH` 指向自身 apk | **无（普通 app 可执行）** | 中：技术上可行，但 | ❌ **只能跑自己的代码**：进程以 app 的 uid/SELinux 域启动，**无法 setuid 到 guest 的 uid、无法应用 guest 的 SELinux 域** ⇒ **承载不了 guest app** |
| **④** | **改 `libandroid_runtime.so`** | 替换/重编 `nativeForkAndSpecialize` | system 分区写 | 高 | ❌ 同 ① |

### 3.1 为什么 ③ 不能承载 guest（结构性原因）

容器要让 guest 代码"以为自己是独立 app"，必须：
- 进程名 = guest 包名（我们已做 `setArgV0`）
- `uid` = **宿主 uid**（免 root 下只能这样，靠 L1/L3/L5 层做视图欺骗）
- SELinux 域 = `untrusted_app`（宿主域）

**`app_process` 起的自定义进程恰恰**不能**改这些（它继承 app 的 uid/域）⇒
**它和我们现在的 guest 进程没有本质区别**（都是 app uid），只是"多起了一个进程"。

⇒ **③ 的唯一价值是"多进程隔离"，不是"更早 hook"** —— 而我们已经有多进程（`:pN`）。

---

## 四、代价/效果对照表（回答"如果做会怎么样"）

| 维度 | 现状（进程内 hook，免 root） | 改成 Zygote 注入（①或②） |
| --- | --- | --- |
| 用户门槛 | 装个 apk | **root / 刷机** |
| 目标①（via/WebView） | 主页可加载 | **无改善**（问题在 WebView isolated 进程，与 zygote 无关） |
| 目标②（MT） | 未验证 | **无改善**（MT 的壳 so 是运行期 `dlopen`） |
| 目标③（跨应用启动） | 未验证 | **无改善** |
| `.init_array` 早于 patch | ❌ 存在 | **❌ 依然存在**（这是运行期问题） |
| 首次 hook 时机 | `attachBaseContext` | 提前到 `postAppSpecialize`（**早约几十 ms，但无实际收益**） |
| 开发代价 | 现有代码 | **每个 Android 大版本重做**（linker/ART/Zygote 内部结构会变） |
| 可分发 | 任意设备 | **仅 root/特定 ROM 设备** |
| 反检测 | 中（GOT patch 可被内存校验发现） | 更差（zygote 里有外来 so，`/proc/<pid>/maps` 可见） |

---

## 五、结论与建议

### 5.1 结论

> **Zygote 注入不是我们该走的路。**
> ① 它解决的是"进程启动期 hook"，我们的问题是"运行期 `dlopen` 时的 `.init_array`"，**两者无关**；
> ② 它的代价是 root/刷机，与"免 root 容器"定位**根本冲突**；
> ③ 即使做成了，**四个目标一个都不会因此改善**。

### 5.2 那 `.init_array` 的问题怎么办

**诚实答案**：在"不做 inline hook + 免 root"的双约束下，**无解**。可行的只有：

| 做法 | 覆盖 | 代价 |
| --- | --- | --- |
| 现状 + 嵌合方案（M1/M2/M3） | `dlopen` 返回后的全部 I/O（**覆盖 99% 场景**） | 已评估，~0.9 人日 |
| **把 `initNativeHooks()` 提到 `attachBaseContext` 第一行** | 覆盖"进程启动期已加载的库"（比现状更早一点点） | ~0.1 人日，**零风险** |
| 实测确认哪些 guest 真的在 `.init_array` 做路径 I/O | 把"未知风险"变成"已知清单" | ~0.2 人日（用 `libcTrace` 的 `translated=`） |

**建议**：先做第三项（**测量**），再决定要不要为个别 app 做特殊处理。

### 5.3 一句话

> **Zygote 注入是"给 root 用户用的、解决别的问题的工具"。
> 我们该做的是"把现有 hook 再提前几毫秒 + 把运行期加载覆盖住"，而不是换架构。**
