# 代码镜像总览：`core/hook/src/main/cpp`（2026-12-14，目录化重构后）

> 一文件一文档（规则 7）。本目录下每个 `.md` 与源码**同路径同命名**；本文是总览 + 用法。
> 设计与进度见 `docs/设计/设计-native目录化与模块化-20261214.md`；实机验证见
> `docs/输出/记录/记录-20261214-目录化重构后实机测试.md`。

## 一、目录结构（T0–T8c 完成后）

```
cpp/
├── native-hook.cpp        # 门面：33 个 JNIEXPORT（T9 将搬入 bridge/）
├── log.h                  # LOGI/LOGD/LOGW/LOGE + JNI_ENTRY_ONCE
├── state/                 # 全部可变全局状态（native_state.h 声明 / .cpp 唯一定义，134 个变量）
├── bridge/                # JNI 门面（jni_selfcheck.cpp 已落地；bridge_*.cpp 骨架待 T9）
├── hooks/                 # E 类 libc 入口（io/fs/loader/proc/net）
├── install/               # GOT/PLT 安装 + 延迟 patch + Runtime.nativeLoad hook
├── procspoof/             # /proc 伪造（spoof_content / spoof_fd）
├── path/                  # 路径隐藏/重定向薄包装（redirect.cpp）
├── seccomp/               # 三级目录：filter/ handler/ arm/ segvw/ notify/ + seccomp_core(宏+asm)
├── javaio/                # Java 层 I/O 重定向（refs / linux_hooks / ufs_hooks / install）
├── diag/                  # 诊断（libc_trace / observe / prop_trace / fs_stats / hook_stats）
└── core/                  # 纯逻辑（host 可测，禁止 include JNI/Android 层）：
    ├── path/{path_rules,path_pattern,path_spoof,diag_path}
    ├── proc/{proc_spoof,maps_line}
    ├── lib/{lib_filter,lib_name,got_patch,observe_filter}
    └── diag/{diag_ring.h, diag_channels.inc}
```

**行数**：`native-hook.cpp` 从 **8543**（重构前）→ **1599**（T8c 后）；T9 后目标 ≤300。

## 二、依赖方向（单向，禁止反向）

```
bridge/ (JNI)  ──► hooks/ install/ procspoof/ path/ seccomp/ javaio/ diag/ ──► core/*
hooks/         ──► path/ procspoof/ diag/ ──► core/path, core/proc
seccomp/       ──► diag/ ──► core/path, core/lib（seccomp 内部用 seccomp_internal.h）
state/         ◄── 任何模块可 include（只读声明；写只在属主模块）
```

- 每个一级目录有且只有一个 **`*_api.h`**（对外声明）+ 可选的 **`*_internal.h`**（模块内部跨文件声明，如 `seccomp/seccomp_internal.h`）。
- 头文件只放**声明**；**定义**只在对应 `.cpp`（唯一例外：`core/diag/diag_ring.h` 是 header-only 模板）。
- `core/*` 不得 include 任何非 core 头（保证 host g++ 可测）。

## 三、用法（改代码时怎么下手）

### 3.1 加/改一个 libc hook 入口
1. 入口函数放 `hooks/io_hooks.cpp`（或 fs/loader/proc/net 对应文件）；
2. 若要被 `g_hook_entries` 表引用 → 在 `hooks/hooks_api.h` 声明（去 `static`）；
3. 把 `{"符号名", (void*)hooked_xxx, (void**)&real_xxx}` 加进 `install/plt_install.cpp` 的 `g_hook_entries`；
4. `real_xxx` 类型/变量在 `state/native_state.h`（`orig_xxx_t` typedef + `extern orig_xxx_t real_xxx;`）。

### 3.2 加一个 JNI 导出
1. 函数名严格 `${Java_com_nextvm_core_hook_*_method}`，必须 `JNIEXPORT ... JNICALL` 且位于 `extern "C"` 内；
2. 首行加 `JNI_ENTRY_ONCE("method")`；
3. 往 `bridge/jni_selfcheck.cpp` 的 `kExpectedExports` 里加一行（自检才能发现漏导出）；
4. 跑 `node tools/lint/check-jni-contract.mjs`（Kotlin `external fun` ↔ C++ `JNIEXPORT` 数量/名字）；
5. T9 之后函数放 `bridge/bridge_*.cpp`（按域分）。

### 3.3 加一个全局状态
- 只在 `state/native_state.h` 加 `extern` 声明（按域分区），在 `state/native_state.cpp` 加定义（保留初值）；
- 不要把可变状态重新 `static` 在别的 `.cpp`（跨 TU 看不见）。

### 3.4 加一个 seccomp 过滤版本
- BPF 程序写进 `seccomp/filter/filter_install.cpp`（`sc_install_filter_ex_*` 家族）；
- 归因/正则工具在 `seccomp/filter/filter_attr.cpp`；
- 若需跨文件调用：声明放 `seccomp/seccomp_internal.h`；给 seccomp 之外的入口才放 `seccomp/seccomp_api.h`
  （目前仅 `sc_arm` / `sc_refresh_modules`——后者是 `extern "C"`）；
- 条件编译：aarch64-only 的函数用 `#if defined(__aarch64__)` 包裹（32 位能编过）。

### 3.5 本地校验（毫秒级）
```powershell
node tools/lint/check-cpp-includes.mjs      # 引号 include 可解析 + CMake 覆盖全部 .cpp
node tools/lint/check-jni-contract.mjs     # JNI 契约
node tools/analyze/native-map.mjs --compare tools/tmp/old-native-hook-t0.cpp --file _ref/ShitJumpingVM/core/hook/src/main/cpp
# CI：push → native-syntax.yml（NDK -fsyntax-only，<1 分钟）→ 绿后 container-build.yml
```

## 四、本轮已登记的结构性偏差（有意为之）

| 偏差 | 原因 |
| --- | --- |
| 去掉跨模块调用的 `static`（匿名 namespace 内函数变外部链接） | 拆 TU 必需；C++ 符号在本库内 ≥1 处定义受链接器约束 |
| `sc_arm` 放到 `seccomp/arm/sc_arm.cpp` 的**全局作用域**（不是匿名 namespace） | 供 JNI `nativeArmSeccompDiag` 调用 |
| 默认参数统一移到**声明处**（`sc_install_filter_ex*`、`build_spoofed_*`、`make_proc_spoof_fd`、`patch_library_got`、`ns_trace_libc_call`） | 避免「redefinition of default argument」 |
| `diag/observe.cpp`（`ns_observe_only` 首次命中）、`diag/libc_trace.cpp`（首次追踪）各 +1 条一次性 `LOGI` | 验证产物里功能实际执行（用户 2026-12-14 要求） |
| `jni_selfcheck()` 在 `nativeInit` 里跑一次 `dlopen(..., RTLD_NOLOAD)` + `dlsym` 33 个导出 | 防漏 `extern "C"`/visibility 的沉默失效；**不 `dlclose`** |
| `bridge/bridge_*.cpp` 仍是 T0 骨架 | T9 尚未执行（不紧急） |

## 五、历史与提交

| 批 | 提交 | 说明 |
| --- | --- | --- |
| T0 骨架 | `e145784` | 44 个空骨架 + CMake |
| T1 状态 | `0736e47` | 134 变量 → `state/` |
| T2 core | `79522fa` | `core/{path,proc,lib,diag}` |
| T3 diag | `4309521` | 5 个 diag 文件 + `log.h` |
| T4 install | `58f283c` | plt/late/runtime_load + `install_api.h` |
| T5 hooks | `76fd281` | 5 个 hooks 文件 + `path/`、`procspoof/` 声明 |
| T6 path/procspoof | `d6470c7` + `bb6bc4e` | 实现搬入 |
| T7 javaio | `546bde3` + `4304027` | 4 个 javaio 文件 |
| T8a seccomp | `b92cdac` + `4692c17` | 整段 → `seccomp_core.cpp` |
| T8b/T8c | `d9cbfcd` + `36b8f6c` + `dc7dc10` | 三级目录 11 文件 + `seccomp_internal.h` |
| JNI 日志 | `a712bd1` | `jni_selfcheck.cpp` + `JNI_ENTRY_ONCE` |
