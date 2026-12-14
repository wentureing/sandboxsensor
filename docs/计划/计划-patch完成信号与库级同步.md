# 计划：patch「完成信号」与「库级同步 patch」（2026-12-01 设计，待执行）

- 状态：**设计完成，本轮不实现**（用户 2026-12-01 决定：本轮迭代结束后再执行）
- 背景：探针 `N07/N09` 在多 guest 场景只能 `skipped`；根因是"patch 完成"这件事**没有可靠信号**，
  且 guest 调用 `open` 时可能早于 patch
- 相关：`变更-20261201-patch-pass-debounce.md`、`代码镜像/core/hook/cpp/core/lib/got_patch.md`

## 一、问题陈述

| 事实 | 说明 |
| --- | --- |
| `patch_thread_main` 是**每进程一个** | `start_patch_thread_once()` 用 `static std::atomic<bool>`，所以"本进程 patch 进度"在容器内是精确已知的 |
| 但**没有导出** | 只能靠 `hook-syms.log`（容器级共享文件）间接推断 |
| `hook-syms.log` 里新旧实例 `libprobe.so` 路径**完全相同** | 无法区分"这行是我的"；现在靠"进入等待后新增的行"近似（`libprobePatchedSince`） |
| 若 pass 在探针进入等待**之前**完成 | `base` 已包含那行 → 永远等不到 → 只能 skipped（R2b 实测） |
| 多 guest 同时写同一文件 | 互相干扰 |

**更深的问题**：任何真实 app（via/Chrome/游戏）**不知道容器存在**，更不会"等 patch"。它只管调 `open()`。
所以"给探针加更准的等待信号"只是治标；治本是**让 guest 不需要等**。

## 二、三条路（按"让 guest 不关心"的程度）

### 路 A（推荐终态）：加载时**同步 patch 单库**

```c
void* h = real_dlopen(name, flags);
if (h != nullptr) patch_one_library_by_handle(h);   // 只 patch 这一个库，不是全量遍历
return h;
```

- **效果**：调用者拿到句柄时该库 GOT 已改写 → 该库**第一次** `open` 就走 hook，guest 无需知道 patch 存在。
- **与历史的关系**：B′ 异步化是为了避免**全量遍历（1.9 万库）**卡在 `dlopen` 返回点；
  **单库**成本量级完全不同（一个 `.rela.plt` 通常几十~几百项）。
- **前提**：必须在 `real_dlopen` 返回**之后**做（linker 已完成重定位，不会踩 `d_ptr` 未重定位）。
- **异步线程降级为"补漏"**：处理不经 `hooked_dlopen` 的加载（`android_dlopen_ext` 变体、
  `__loader_android_dlopen_ext`、失败重试）。`late_passes` 会接近 0。
- **风险控制**：加**单库耗时上限**（如 >5ms 记一笔并转异步补漏），避免超大库拖慢加载。

### 路 B（不做，记录）：让未 patch 时结果也正确

把 `/data/data/<guest>` 在真实 FS 里也做出来（bind mount / fuse / symlink → 沙箱），
未翻译的 `open` 也能成功。

- 优点：真正零时机依赖
- 否决理由：需要 mount 能力（容器无 root）；且与"隔离"目标冲突（真实路径可见）
- 若将来拿到 mount 能力可重估

### 路 C（现状兜底）：接受首调可能漏，但"不漏不崩"

未翻译的 `open` 返回 `ENOENT`（看起来像"文件不存在"），不泄漏到宿主、不崩溃。
- 真实 app：首次读失败 → 多数会重试或走别的分支（via 实测可用）
- 探针：`N07/N09` 记 `skipped`（诚实三态）
- **这条已实现**，保证最坏情况不危害

## 三、"完成信号"的分层设计

### 层 1：进程内状态（唯一真相源）

```c
struct PatchProgress {
    std::atomic<uint64_t> generation{0};     // 每完成一趟 pass +1
    std::atomic<int>      last_added{0};     // 最近一趟新 patch 的库数
    std::atomic<int>      applied_total{0};  // 累计打上的符号数
    char recent_libs[8][64];                 // 最近 patch 过的库 basename（环形）
    std::atomic<int>      recent_n{0};
};
static PatchProgress g_patch_progress;       // 每进程独立
```

### 层 2：每进程导出文件（guest 唯一能读的通道）

```
<容器 filesDir>/patch-progress-<pid>.txt
内容：gen=3 applied=12 libs=2 recent=libprobe.so,vendor.so ts=1796216231
```

- **路径含 pid** → 多 guest 无竞争，且不会被旧实例骗
- **原子写**：先写 `patch-progress-<pid>.tmp` 再 `rename()`，读方永远看到完整快照
- **必须走规则 20 的 TSV 三件套**（`diag_channels.tsv` → `gen-diag-channels` → `check-diag-channels`），
  否则 C++ 侧 `is_container_diag_path` 不认该文件名，Java IO 配额会被它占满

### 层 3：等待协议（探针侧）

```java
File f = new File(".../patch-progress-" + Process.myPid() + ".txt");
while (now < deadline) {
    String s = readAll(f);
    if (s != null && s.contains("recent=") && s.contains("libprobe.so")) break;
    sleep(50);
}
```

判据从"看到过某行"变成"**本进程的 patch 进度里确实包含我的库**"。

### 层 4（可选，仅容器内 app 可用）：同步 JNI

`nativeWaitPatchIdle(timeoutMs): Boolean` —— 等 `generation` 稳定 300ms 后返回。
**探针是独立 APK 调不到**，只对容器内 guest 有意义。

## 四、若走路 A，"完成"的定义会升级为**库级**

| 现在 | 路 A 之后 |
| --- | --- |
| `generation`（进程跑了几趟） | `lib_patched(base)` —— 这个库 patch 完没有 |
| 探针必须 `awaitLibprobePatched(10s)` | 探针**不需要等**（`dlopen` 返回即已 patch） |
| `patch-progress-<pid>.txt` 作为**判据** | 降级为**观测**（看有没有走补漏） |

两层并存：库级同步负责"不需要信号"，进程级进度文件负责"可观测"。

## 五、"不知情的程序"会发生什么（现状 vs 路 A）

| 程序类型 | 现状 | 路 A 之后 |
| --- | --- | --- |
| `System.loadLibrary` 加载 .so（via/多数） | 加载后有几十~几百 ms 窗口期 | **无窗口** |
| `android_dlopen_ext` 直接加载（部分加固壳） | 同上 | 同上 |
| **裸 `syscall(SYS_openat)`**（反检测） | 永远不走 hook | **仍然不走**（原理边界，非时机问题） |
| Java 层 I/O | 走 `libcore.io.Linux`；`javaIo=0` 时用沙箱真实路径 | 不变 |
| 完全静态链接（无 PLT） | 无法 patch | 不变 |

⇒ "guest 完全不关心"有一个**上限**：裸 syscall 与静态链接永远绕过 hook，属于设计边界（`STATUS.md` 已登记"明确不做"）。

## 六、迭代顺序（本轮之后）

| 序 | 批次 | 内容 | 判据 |
| --- | --- | --- | --- |
| 1 | 完成信号 | `patch-progress-<pid>.txt`（TSV 三件套）+ 探针 `H9.patch_progress` | 探针 + via 同时存在时 `N07/N09 = ok`；不再依赖 baseline offset |
| 2 | **单库同步 patch（路 A）** | `hooked_dlopen` / `hooked_android_dlopen_ext` 返回前 patch 该库；异步线程降级为补漏 | **未等待**时 `N07/N09` 也 ok；`late_passes` ≈ 0 |
| 3 | 观测收尾 | `H8` 判据从"passes ≤ N"改为"空跑率 ≤50%"；加 `lib_patched` 计数 | 判据反映实际能力，不为绿放宽 |
| 4 | B 方案（可选） | pending 队列只 patch 新库 | 与 2 叠加后基本无全量遍历 |

## 七、明确的风险

| 风险 | 处置 |
| --- | --- |
| 步骤 2 退化成"在 `dlopen` 返回点做全量遍历" → 回到 B′ 之前的时序问题 | 严格「只碰这一个库、不做全量扫描、不长时间持锁」；加单库耗时上限并记录 |
| 某些库 patch 失败（RELRO/无 PLT） | 记入补漏队列，由异步线程重试；不阻塞 `dlopen` 返回 |
| `patch-progress` 文件写失败 | 探针按"未就绪"处理（skipped），不影响其它项 |
| 热路径新增开销 | 同步 patch 只在 `dlopen` 返回点（低频）；单库解析不加锁 |
