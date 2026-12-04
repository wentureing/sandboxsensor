# 调研：冷启动时"冻结 guest 等 patch"是否允许/需要（2026-12-03）

- 问题：能否在冷启动阶段暂时冻结 guest，专门把 patch 做完再放行？
- 结论：**允许，但必须限定为"只阻塞 guest 主线程"；优先级低于 F2（单库同步 patch），建议先做"只观测不阻塞"**
- 相关：`计划-patch损耗优化.md`、`记录-20261203-探针冷热启动差异与patch时机.md`

## 一、三种"冻结"的可行性与致命差异

| 方式 | 机制 | 可行性 | 关键问题 |
| --- | --- | --- | --- |
| **A. 启动链闸门**（推荐） | 在容器控制的启动点阻塞 **guest 主线程**，等 patch 静默或超时 | ✅ 容器本来就控制这些点 | ANR（5s）/ ART watchdog（60s）风险 |
| **B. `SIGSTOP` / `SIGCONT`** | 停住整个进程 | ❌ **不可用** | **patch 线程在同一进程里**，SIGSTOP 会把它一起停 → 永远等不到 patch 完成 → **死锁** |
| C. cgroup freezer | 内核级冻结 | ❌ 无权限 | — |

**结论**：所谓"冻结 guest"必须理解为 **"只阻塞 guest 主线程，不动 patch 线程"**。
任何"冻结整个进程"的做法都会把 patch 线程一起冻死 —— 这是硬约束，不是风险偏好。

## 二、闸门能解决什么、不能解决什么

容器完全控制 guest 启动链，天然的闸门就在：

```
GuestApplicationFactory.attachBaseContext
  → LoadedApkApplicationPatch / ActivityThreadApplicationPatch
  → ApplicationOnCreateInvoker.invoke(application)     ← 闸门可放在这里之前
  → ContentProviderInitializer
  → Activity.onCreate / onResume
```

| 能解决 | 不能解决 |
| --- | --- |
| 闸门**之前**已加载的库，保证在 guest 跑业务代码前已 patch | 闸门**之后** `dlopen` 的库（仍需事后 patch） |
| 冷启动时"探针跑到 J26 而 libprobe 还没 patch"的窗口 | 库自己的 `.init_array` / `JNI_OnLoad` 里的 I/O（早于任何闸门） |
| 非 `dlopen` 路径加载的库（`android_dlopen_ext` 变体）可被"等静默"覆盖 | patch 本身很慢时（遍历 1.9 万库），闸门只能"多等一会儿"，不能变快 |

**核心限制**：闸门是"**等**"，不产生"**更快**"。它把不确定性从"探针跑到哪算哪"变成"明确等 N ms"。

## 三、与 F2（单库同步 patch）的关系

| 方案 | 保证 | 代价 | 风险 |
| --- | --- | --- | --- |
| **F2 单库同步** | 每个库**首次调用**即已 patch | 几十 µs/库（在 `dlopen` 返回点） | 极低（`repatch_loaded_libs` 已长期验证） |
| 闸门（阻塞等待） | 闸门时刻已加载的库都 patch 完 | 一次等待，可能数百 ms | **ANR / watchdog / 启动变慢** |

**F2 是根治，闸门是兜底**：
- 有 F2 后，`dlopen` 路径不再需要等；
- 闸门剩下的价值是覆盖"非 `dlopen` 路径"与"patch 失败重试"。

## 四、如果要做闸门：最小设计

```kotlin
// 在 ApplicationOnCreateInvoker.invoke 之前调用
fun awaitPatchQuiescent(timeoutMs: Long = 2000): Boolean {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < deadline) {
        if (NativeHookBridge.nativePatchIdle()) return true   // 新增 JNI
        Thread.sleep(20)
    }
    GuestBreadcrumb.log("v150-patch-gate TIMEOUT ${timeoutMs}ms")  // 诚实记录，不静默
    return false   // 超时放行
}
```

需要新增一个只读 JNI：

```c
JNIEXPORT jboolean JNICALL
Java_..._nativePatchIdle(JNIEnv*, jobject) {
    // 无 dirty 且 patch 线程不在遍历中
    return (!g_patch_dirty.load(acquire) && !g_patch_busy.load(acquire)) ? JNI_TRUE : JNI_FALSE;
}
```

**必须带的约束**：

| 约束 | 原因 |
| --- | --- |
| **超时 ≤ 2s**（严格） | 主线程阻塞 > 5s 会 ANR |
| **超时后放行并记日志** | 不能因为 patch 慢就让 guest 起不来 |
| **只放在 `Application.onCreate` 之前一个点** | 多个闸门会成倍放大启动时间 |
| **不做在 `attachBaseContext` 里** | 那时 guest 可能还没加载完必要的库 |
| **`nativePatchIdle` 只读** | 不能改动 patch 状态 |
| **release 默认关闭** | 闸门是调试/兜底手段，不该进生产默认路径 |

## 五、更划算的中间方案：**只观测，不阻塞**

在闸门位置**只记录**"此刻 patch 是否已完成"，不等待：

```kotlin
val idle = NativeHookBridge.nativePatchIdle()
GuestBreadcrumb.log("v150-patch-gate observe idle=$idle at onCreate")
```

价值：
- **零风险**（不阻塞主线程）
- 直接回答"F2 做完之后还有没有冷启动窗口" —— 如果 `idle=true` 一直成立，就证明 F2 足够，闸门不必做
- 可作为 `H` 系列探针项的判据来源

## 六、结论与建议顺序

| # | 结论 |
| --- | --- |
| 1 | **允许**"冻结"，但只能"阻塞 guest 主线程"；**禁止 SIGSTOP / cgroup**（会同进程冻死 patch 线程） |
| 2 | **优先级低于 F2**：闸门是"等"，F2 是"更快 + 更早"，后者根治 |
| 3 | **先做零风险的观测**：在 `ApplicationOnCreateInvoker` 前记一行 `patch idle=?`，用它判断 F2 之后是否还需要闸门 |
| 4 | 若观测显示仍有窗口（`idle=false` 经常出现），再实施闸门（超时 2s、record-only 默认开） |
| 5 | 闸门永远不是"解决 patch 慢"的手段 —— 慢要靠 F1/F2/F3 降损耗 |

## 七、与既有计划的关系

- 本讨论**不改变** `计划-patch损耗优化.md` 的 F1→F4 顺序；
- 闸门（若做）作为**F2 之后的兜底**，排在 F4 之后；
- "只观测"的那一行**可以并入 F2 的实现批次**（同一处改动 `ApplicationOnCreateInvoker`，成本近零）。
