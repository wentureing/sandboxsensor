# 调研：google/minijail 是什么、有没有 WebView 支持（2026-12-16）

> 仓库：https://github.com/google/minijail（已浅克隆到 `_ref/minijail`）
> 触发：用户要求「了解这个项目，检查是否有 webview 支持」（延续寻找 WebView 支持方案）

## 一、Minijail 是什么

- README 自述：**sandboxing and containment tool used in ChromeOS and Android**；两种形态：
  1. 可执行 `minijail0`：启动并沙箱化其它程序；
  2. 库 `libminijail`（C/Rust）：代码自己给自身进程套沙箱。
- 手段：**seccomp-bpf 系统调用白名单**、namespaces（mount/pid/net/user/ipc/uts）、capabilities 裁剪、chroot、rlimits、`LD_PRELOAD` 等。
- 威胁模型（README 明确）：**用于给系统内已知二进制套沙箱**（缓解服务被攻破/confused-deputy）；**不是**给不受信任的/攻击者控制的代码做安全运行用。
- 目录：`bpf.c`/`syscall_filter`（seccomp）、`libminijail.c`、`config_parser.c`、`policies/`（仅 `cros_default_v0.policy`）、`tools/`、`rust/`、`Android.bp`（Android 构建入口）。

## 二、有没有 WebView 支持？——**没有**

- `git grep -n -i 'webview\|zygote'`（`_ref/minijail`，同 HEAD）**零匹配**：仓库里没有 WebView 相关代码、策略、示例。
- README 只有一句「used in ChromeOS and Android」，无任何 WebView 说明；`policies/` 里也只有 ChromeOS 默认策略。
- 结论：Minijail 是**通用进程沙箱库**，**没有任何 WebView 专门支持**。

## 三、Android 的 WebView 沙箱其实在别处（不是 minijail 仓库）

- WebView 的渲染进程由 **`webview_zygote`**（从 app_process zygote 派生）fork 出 `isolated_app` 进程；相关规则在 AOSP 的 `system/sepolicy`：
  - `private/webview_zygote.te`（`webview_zygote` → `isolated_app` 的 domain transition、capabilities 等）；
  - `private/isolated_app.te`（isolated_app 可继承 webview_zygote 的 fd 等）；
  - seccomp：**`webview_zygote` 套 SYSTEM seccomp 策略**，WebView 渲染进程继承（bionic 的 seccomp 白名单提交说明）。
- 我们设备上也能看到：`webview_zygote`（pid 4308 常驻）、`com.google.android.webview:webview_apk` / `webview_service` / `sandboxed_process0` 等进程（`ps`/`am_cpu`/`logcat`）。
- 这些是 **AOSP 系统层（sepolicy + bionic seccomp）**，与 `minijail` 仓库无关。

## 四、对「容器 WebView 问题」有没有用？——没有直接帮助

- 我们要解决的问题是 **Java 层**的：guest 里 Chromium `BuildInfo.getAll()` 查 `getPackageInfo("com.nextvm.app")`，容器按用户要求隐藏该包 → 返回 null → `ExceptionInInitializerError` → `NoClassDefFoundError: WV.db` 崩（上一轮已确认）。
- Minijail 解决的是 **native 进程的系统调用/权限/命名空间沙箱**，不触碰 Java 层 `IPackageManager` 代理与包可见性 → **对 BuildInfo 冲突无解**。
- 容器是普通 app（无 root），**不能**为系统的 WebView 进程设置 namespace/chroot/seccomp；WebView 的渲染进程是系统 `webview_zygote` 的 isolated_app，本来就由系统沙箱。
- 结论：**不引入 Minijail 作为 WebView 支持方案**。WebView 支持仍按前面的结论：
  1. `getPackageInfo("com.nextvm.app")` 只对 WebView 调用放行 → 用 **ClassLoader 判据**（`StackWalker` 取帧的 `getDeclaringClass().getClassLoader()` 比对 WebView 的 PathClassLoader，探针 W31 已证 `/product/app/WebViewGoogle64/WebViewGoogle64.apk` 的 CL 与 guest CL 不同）；
  2. 过渡兜底：紧邻帧判据（`BuildInfo` 紧接在 `ApplicationPackageManager.getPackageInfo` 之后）；
  3. 根治（可选、成本高）：给 WebView 的 `ContextUtils` 一个 guest 身份 Context（只覆盖 `getPackageName()`）。
- 唯一可借鉴的思路（概念层）：minijail 的「**白名单策略文件 + 按需最小权限**」与我们 `PackageVisibilityPolicy`/`pathFidelity` 的白名单风格一致——但不需要引入它的代码。
