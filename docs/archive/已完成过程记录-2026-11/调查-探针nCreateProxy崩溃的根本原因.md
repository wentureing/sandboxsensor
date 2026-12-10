# 调查：探针 `nCreateProxy` 崩溃的根本原因（2026-11-29）

## 一、现象

探针每次启动：UI 闪一下 → 进程 SIGSEGV。`report` 从不生成。
`applied=0`（关加载监视）时崩 1 次，`applied=2`（开）时崩 6 次。

## 二、决定性证据：容器 watchdog 抓的 main 线程栈

`stackdump-6047.log`（t+0.3s，main RUNNABLE）：

```
at android.graphics.HardwareRenderer.nCreateProxy(Native Method)      ← 卡/崩在这
at android.graphics.HardwareRenderer.<init>(HardwareRenderer.java:211)
at android.view.ThreadedRenderer.<init>(ThreadedRenderer.java:341)
at android.view.ThreadedRenderer.create(ThreadedRenderer.java:231)
at android.view.ViewRootImpl.enableHardwareAcceleration(ViewRootImpl.java:2462)
at android.view.ViewRootImpl.setView(ViewRootImpl.java:1841)
at android.view.WindowManagerGlobal.addView(WindowManagerGlobal.java:483)
at android.widget.PopupWindow.invokePopup(PopupWindow.java:1759)
at android.widget.PopupWindow.showAtLocation(PopupWindow.java:1507)
at com.sandbox.probe.UiProbe.run(UiProbe.java:64)                     ← 探针的 UI 测试
at com.sandbox.probe.ProbeActivity.onCreate(ProbeActivity.java:30)    ← 在 onCreate 里跑
...
at com.nextvm.core.virtualization.engine.ActivityThreadHook.installMainLooperCrashGuard$lambda$5(ActivityThreadHook.kt:154)
```

**⇒ main 线程停在 `nCreateProxy`（GPU 代理初始化）**，watchdog 因此在 t+0.3s 抓栈。

## 三、三层根因

### 层 1（探针）：`PopupWindow` 在 `onCreate` 里 show

`UiProbe.run()` 在 `ProbeActivity.onCreate` 第 30 行被调用，随即 `PopupWindow.showAtLocation`。
此时 decor 尚未 attach，`PopupWindow` 仍需 `addView` → **触发 `enableHardwareAcceleration`** → `nCreateProxy`。

**这正是已知缺陷 D5**（记录为 `BadTokenException`）。**在正常设备上它抛 Java 异常（可捕获）；在容器里升级成 native 崩溃。**

### 层 2（放大）：加载监视 hook 在 **EGL/GLES 加载路径**上做全量 patch

`hook-syms.log` 实测：

```
load monitor hit exit=__loader_android_dlopen_ext file=/vendor/lib64/egl/libEGL_adreno.so who=libvndksupport.so
load monitor hit exit=__loader_android_dlopen_ext file=/vendor/lib64/egl/libGLESv1_CM_adreno.so who=libvndksupport.so
load monitor hit exit=__loader_android_dlopen_ext file=/vendor/lib64/egl/libGLESv2_adreno.so who=libvndksupport.so
```

我们的 `hooked_loader_android_dlopen_ext` 在返回后**立刻**调 `patch_newly_loaded_libraries()`：

- `dl_iterate_phdr` 遍历 **8 000+ 已加载库**
- 对命中的库做 `mprotect(RW)` → 改 GOT → `mprotect(R)`（`slots=17` 即 17 次）
- 全程**持有 `g_mutex`**

⇒ **这段重活被插进了 GPU/图形栈初始化的关键路径**。EGL 初始化对时序敏感，被这样打断后
`nCreateProxy` 卡住/失败 → main 线程停住 → watchdog → 进程被杀/崩。

**数据吻合**：关掉加载监视（不走这段）→ 崩 1 次；开着 → 崩 6 次。

### 层 3（本质）：把"重活"放进了 `dlopen` 的返回路径

`dlopen` 的返回点是一个**被多方调用、时序敏感**的位置（ART 加载 native 库、GPU 初始化、WebView 加载…）。
在那里做"全量扫描 + 多次 `mprotect`"属于**架构层面不合适**：

| 问题 | 说明 |
| --- | --- |
| 耗时 | 8 000 库遍历 + 17 次 mprotect，几十~几百 µs，且随库数量增长 |
| 锁 | 持 `g_mutex`，与其它 patch 路径互斥 |
| 时序 | 打断了调用方（GPU/vulkan/ART）的初始化顺序 |
| 放大 | 把"调用方本可容忍的一次 dlopen"变成"可能的超时/失败" |

## 四、结论

> **不是"探针时机错"这一个原因。真正的链条是：**
> **① 探针在 `onCreate` 里 show `PopupWindow`（D5，本应抛可捕获异常）**
> **→ ② 触发 `enableHardwareAcceleration` / `nCreateProxy`**
> **→ ③ 而此时加载监视 hook 正在 EGL/GLES 的 `dlopen` 返回路径上做全量 patch（8 000 库 + 17 次 mprotect + 持锁）**
> **→ ④ GPU 初始化被拖住/失败 → main 线程停止 → 崩溃。**
>
> **A1（关）崩 1 次 vs A2（开）崩 6 次**，就是这个链条的量化。

## 五、验证方法（三选一，从最小开始）

| # | 实验 | 判据 |
| --- | --- | --- |
| **V1（最小）** | `hooked_*dlopen*` 里**跳过图形栈库**（`file` 含 `egl`/`GLES`/`vulkan`/`adreno`/`llvm-glnext`）→ 不触发全量 patch | 崩次数从 6 降到 ~1 |
| V2 | 把 `patch_newly_loaded_libraries()` 移出 hook：hook 里只置 `g_patch_dirty`，由 200ms 轮询统一 patch | 崩次数 ≈ 1，且 `applied` 仍能到 2 |
| V3 | 修 `UiProbe` 时机（`onWindowFocusChanged` + try-catch） | 即便 hook 不修，探针也能跑完（`P25/P26` 记 fail） |

**建议 V3（探针，必须）+ V1（容器，最小有效）一起做**；V2 作为后续架构改进。

## 六、为什么 via 不受影响

| guest | 是否触发 `PopupWindow` + hardware acceleration | 是否有 native 库被 patch | 结果 |
| --- | --- | --- | --- |
| **via** | 否（只渲染 WebView，硬件加速早已就绪） | 无（`so count=0`） | ✅ 正常，**能加载 bing** |
| **探针** | **是**（`UiProbe` 在 onCreate） | 是（`libprobe.so`） | ❌ 崩 |

⇒ 两个因素**同时**具备才触发：**"在 onCreate 触发 hardware acceleration" + "此时 hook 正在做全量 patch"**。

## 七、附带修法清单

| 优先 | 位置 | 改动 |
| --- | --- | --- |
| **P1** | `probe/.../ProbeActivity.java` | `UiProbe.run()` 移到 `onWindowFocusChanged` + `runCatching` |
| **P1** | `core/hook/.../native-hook.cpp` | `hooked_*dlopen*` 里对图形栈库加载**直接返回**（不调 `patch_newly_loaded_libraries`），并写一行 `load monitor skip graphics: <file>` |
| P2 | 同上 | `patch_newly_loaded_libraries` 改为 dirty 标志 + 轮询线程
 
## 八、一句话

> **根因是"加载监视的重活被放在了图形栈 `dlopen` 的返回路径上"，
> 它把探针一个本可捕获的 `BadTokenException` 放大成了 native 崩溃。
> 直接诱因（`UiProbe` 在 `onCreate` show `PopupWindow`）也要修，但只修它只是让探针能跑，
> hook 放错位置这个问题仍然存在（任何在 onCreate 触发 hardware acceleration 的 guest 都会中招）。**
