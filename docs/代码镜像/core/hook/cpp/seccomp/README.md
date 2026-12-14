# seccomp 子系统 —— 镜像文档（总览；2026-12-14 已拆成三级目录）

> **2026-12-14 更新**：seccomp 已不在 `native-hook.cpp`。现位于 `seccomp/{filter,handler,arm,segvw,notify}/`（11 个文件）
> + `seccomp/seccomp_core.cpp`（宏与 `nv_seccomp_svc` asm）+ `seccomp_internal.h`。
> 逐文件文档见同目录下各 `.md`；拆分总览见 `../README.md`。以下内容保留为 seccomp 的设计说明。

> **2026-12-10 核对**：仓库里**没有** `seccomp.cpp` / `seccomp.h`；seccomp 相关实现全部在
> **`core/hook/src/main/cpp/native-hook.cpp`**（`grep seccomp` 首处约 L170）。
> 另有 `DiagFiles.kt:11`（日志通道名）、`NativeHookBridge.kt:693`（JNI 入口）、`VirtualEngine.kt:2575`（初始化）。
> **本文描述的设计有效**，只是没有独立 TU —— 想改这块要去 `native-hook.cpp`。

> 代码位置：`core/hook/src/main/cpp/native-hook.cpp`
> 主要符号：`sc_arm()` / `sc_install_filter_ex{,_v89,_v91,_v92}()` / `sc_install_prog()` /
> `sc_serve_notif()` / `sc_handle()` / `sc_supervisor_thread()` / `sc_watchdog_*` / `segtw_*`
> 真机日志：`<宿主 files>/seccomp-diag.log-<pid>.log`（**不是** `debug-trace.log`）

## 职责

**在内核边界观测并代理 guest 的 syscall**，补 GOT/PLT hook 的盲区：GOT patch 只能改 `.so` 的 PLT 调用，
而 `syscall(SYS_openat, …)` 直陷内核时 hook 完全不可见。

- **负责**：按 flag 选择 trap 集合 → 装 seccomp BPF filter → 用 `SECCOMP_RET_USER_NOTIF` 让 supervisor 线程
  接管每次命中（记录 + 代理执行 + 回填返回值）→ 写 `seccomp-diag.log-<pid>`。
- **不负责**：路径翻译本身（那是 `hooked_*` 的职责）；这里只**观测**，个别分支（CM guest 的 `rt_sigaction`）会吞调用。

## 函数

| 函数 | 作用 | 前提 / 副作用 |
| --- | --- | --- |
| `sc_arm(logPath)` | 读 `files/sc-*` flag → 选版本 → 装 filter → 起 supervisor | 必须在 guest 早期调用；flag 必须**在此之前**就位 |
| `sc_install_prog(f, n, notif, tsync, ver)` | 装一个已构造好的 BPF 程序；`ver` 只影响日志标签 | `ver=""` 复现旧格式（v72 无标签） |
| `sc_install_filter_ex[_v89/_v91/_v92]` | 四份 BPF 指令数组（trap 集合不同） | 选路：`v92 ? v92 : v91 ? v91 : v89 ? v89 : v72` |
| `sc_serve_notif(req, resp)` | USER_NOTIF 服务端：分派信号类/路径类/内存类 syscall，写日志并回填 | 由 supervisor 调用；**CCN 155 / 570 行，是全仓最复杂函数** |
| `sc_supervisor_thread()` | 循环 `SECCOMP_IOCTL_NOTIF_RECV` → `sc_serve_notif` | 在 filter 安装**之前**创建（否则它自己的 syscall 会被拦） |
| `sc_watchdog_threads/main()` | 采样线程信号掩码（诊断 SIGSYS 被屏蔽导致强杀） | 仅诊断用 |
| `segtw_*` | CM guest 的同步故障信号见证（SIGSEGV/SIGBUS 等） | 需 `sc-enable-fault-witness`；v106 起默认关 |

## flag（`<宿主 files>/sc-*`，共 9 个）

| flag | 效果 |
| --- | --- |
| `sc-disable-seccomp-diag` | 总关闭（v106）：标记 armed 但不装 filter |
| `sc-empty-filter` | 装"永不命中"的 filter（哨兵全用）——分离"第二个 filter 存在"与"trap 处理"的影响 |
| `sc-trapmask` | 两位十六进制，按位选 trap 哪些路径 syscall（默认 `0x7f`） |
| `sc-lean` | 精简日志 |
| `sc-maps-real` | `build_spoofed_maps` 返回真实 maps（对照） |
| `sc-mmap-syscall` | 选 **v89**（+ mmap/mprotect/memfd_create，带 `PROT_EXEC` 检查） |
| `sc-bss-probe` | v90：INIT 后读 BSS |
| `sc-v91-probe` | 选 **v91**（+ pread64，带 count 检查 + maps 快照） |
| `sc-v92-probe` | 选 **v92**（v89 ∪ v91） |

## 偏差登记

| # | 偏差 | 类型 | 说明 / 观测 |
| --- | --- | --- | --- |
| 1 | **v92 的哨兵基址曾为 `0x3FFFF2xx`，其它三版为 `0x3FFFFFxx`** | **中性 → 已统一**（2026-12-03） | 两者都是"不可能命中的 nr"（aarch64 最大 syscall 号约 452，两值均 > 10^9），**不可观测**。差异无注释说明，疑为抄写笔误。已统一为 `0x3FFFFFxx`，行为不变。校验：`MODE` 行与 `SC*` trap 记录不变（`记录-20261203-N2a零回归.md` §四） |
| 2 | 四份 `sc_install_filter_ex*` 并存（v72/v89/v91/v92 指令数组各自独立） | **必要**（诊断实验需要逐版对比） | 安装段已收敛为 `sc_install_prog`；指令数组保留各自布局（v89 二级分派、v91 count 检查、v92 三套检查） |
| 3 | `SECCOMP_RET_USER_NOTIF` 而非 `RET_TRAP` | **必要** | TRAP 投递 SIGSYS；线程若此刻屏蔽 SIGSYS（bionic 线程启动期），内核**直接强杀且 handler 不执行** → 假死且真凶不可见（v18 教训） |
| 4 | CM guest 的 `rt_sigaction(fault_sig)` 被**吞掉**（返回成功但不执行） | **必要**（诊断专用） | 内核信号座留给 `segvw_handler`；仅当 `a0 ∈ {11,7,4}` 且是本进程线程且 guest 为 CM 包时生效 |
| 5 | `sig=31`（SIGSYS）的 kill/tkill/tgkill 被吞 | **必要** | 防止 guest 借 SIGSYS 触发我们 handler 之外的行为 |
| 6 | supervisor 线程创建早于 filter 安装 | **必要** | 否则它的 `ioctl`/`read` 会被自己的 filter 拦下 → 死锁 |

## 约束与坑

1. **哨兵值必须大于任何真实 syscall nr**。当前用 `0x3FFFFF00..0x3FFFFF17`；改动前先确认仍 > 最大 nr
   （aarch64 Linux 6.x 约 452，Android 私有调用也在 0x2xx 以内）。四版**必须一致**，否则后人会以为是笔误。
2. **trampoline IP 检查不能删**：我们的 `nv_seccomp_svc` 桩（用于绕过 filter 直调 syscall）落在
   `[lo, lo+8)` 区间；BPF 里对 `instruction_pointer` 做两次 `JGE` 比较，命中就 `ALLOW`。删掉会死锁。
3. **flag 必须在 `sc_arm` 之前就位**（guest 启动前），运行中创建无效。
4. **maps fd 要在装 filter 前打开**（v91/v92）：装完之后 supervisor 自己的 `openat` 会被拦。
   打不开时快照记 `SNAP-UNAVAIL`，pread 半边仍工作。
5. **TSYNC 失败要重试无 TSYNC 版本**（`sc_arm` 已实现）：无 TSYNC 只覆盖调用线程与之后创建的线程，
   对 guest 够用。
6. **`sc_serve_notif` 的 `resp->flags`**：`SECCOMP_USER_NOTIF_FLAG_CONTINUE` 表示"让内核照常执行原 syscall"；
   直接 `return false` 而不设 flag 表示"用 `resp->val`/`resp->error` 作为结果"。
7. **日志路径**：`seccomp-diag.log-<pid>` 是**每进程**文件（不是 `debug-trace.log`）。
   排查 seccomp 问题时**先查这个文件的第一行 `SECCOMP-DIAG armed` 与 `MODE` 行**。
8. **验证手法**（2026-12-03 建立）：创建对应 flag → 重启容器 → 启动 guest → 查
   `MODE … v92=1` 且 `SC*` 行存在 = filter 装成功并在工作。安装失败时 `lfd<0` → 不会 armed → 无 `SC*` 行。

## 待办（已知）

| 项 | 说明 |
| --- | --- |
| `sc_serve_notif` 拆解（N-2b） | CCN 155 / 570 行；建议拆 信号类 / 路径类 / 内存类 / 快照 四个子函数 |
| `sc_handle`（CCN 95）、`sc_arm`（CCN 64） | 第二、第三目标 |
| 哨兵常量收敛 | 已统一 v92；下一步可抽 `ScFilterSentinel` 常量，避免四份硬编码 |
