# 记录：`late_passes` 的真正来源 —— Kotlin 的 20 秒兜底轮询（2026-12-04）

- 版本：`container-baseline-v150-e59964c.apk`（v196）
- 结论：`late_passes=34` **不是** patch 系统本身的问题，而是
  `GuestDiagnosticsRegistration` 里一段 **20 秒、每 200ms 一次的兜底轮询**（每轮调一次全量 patch）
- 影响：`H8.patch_passes` 的判据（`passes > 8` fail）**测量对象错了** —— 它把兜底轮询也算成"pass 过多"

## 一、决定性数据

```
late_passes=34   patch_req=0   patch_pass=0   sync_locked=0   sync_patch=10   sync_nf=9
```

| 字段 | 值 | 含义 |
| --- | --- | --- |
| `patch_req` | **0** | `request_patch_pass()` **一次都没被调用** |
| `patch_pass` | **0** | 异步线程 **0 趟** |
| `sync_locked` | **0** | dlopen/nativeLoad 路径 **没有锁冲突**（F1+F2 完全按预期工作） |
| `late_passes` | **34** | 却有 34 次 `patch_newly_loaded_libraries()` 执行 |

⇒ **34 次全部是"直接调用"，与 dlopen、dirty、异步线程都无关。**

## 二、来源：`GuestDiagnosticsRegistration.kt:156-190`

```kotlin
Thread {
    // 前 3s 每 200ms 补一次 patch（兜底"非 libart/libdl 库发起的 dlopen"等
    // M1/M2 覆盖不到的通路），连续 15 次无新增后降为 1s。
    var elapsed = 0L
    var quietTicks = 0
    while (elapsed < 20_000L) {
        val interval = if (quietTicks >= 15) 1_000L else 200L
        Thread.sleep(interval)
        elapsed += interval
        try {
            val patched = nativeHookBridge.patchNewlyLoaded()   // ← 每轮一次**全量**
            val stats = nativeHookBridge.hookStats()
            val applied = APPLIED_RE.find(stats)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            if (applied == lastApplied) quietTicks++ else { quietTicks = 0; lastApplied = applied }
            ...
        }
    }
}
```

**时间线**：前 15 轮每 200ms（3 秒）+ 之后每 1s，直到 20 秒或"patch 静默"后提前退出。
探针实测 34 次 ≈ 6.8 秒的轮询 —— 与"探针启动 4~6s 后 patch 完成"吻合。

**它是什么**：`L6 缺陷`（"bind 之后 patch 触发链断裂"）的修复补丁，
原始注释写明用途是"兜底 M1/M2 覆盖不到的 dlopen 通路"。

## 三、为什么现在可以大幅收敛

| 时代 | 兜底轮询还有必要吗 |
| --- | --- |
| **F1+F2 之前** | ✅ 必要：`dlopen` 只置 dirty，异步线程可能迟迟不跑；且 M1/M2 只覆盖 libart/libdl 两个入口 |
| **F1+F2 之后** | ⚠️ **必要性大幅下降**：三个 dlopen 入口 + `hooked_nativeLoad` 都已改成**同步单库**，加载完立即 patch |

⇒ 现在这段轮询主要在**重复做已经完成的事**（`patch_req=0` 证明它每次调用时"没有新库要 patch"）。

## 四、`H8.patch_passes` 判据失真

`H8` 现在看 `late_passes > 8` → fail。但 `late_passes` 的语义已变：

| 计数器 | 语义 | 现在该不该判 fail |
| --- | --- | --- |
| `late_passes` | `patch_newly_loaded_libraries()` 执行次数（**含 Kotlin 兜底轮询**） | ❌ 不该 |
| **`patch_pass`** | 异步线程实际跑的趟数 | ✅ 该判（现在 0） |
| `sync_patch` | 同步单库成功次数 | ✅ 应该高 |

**建议改判据**：

```java
// 现在
if (passes > 8) throw ...
// 建议
final int asyncPasses = intField(line, "patch_pass");   // 异步真正跑了多少趟
if (asyncPasses > 8) throw ...                          // 或直接看 sync_patch 是否 > 0
```

## 五、下一步（三选一或组合）

| 序 | 事项 | 收益 | 风险 |
| --- | --- | --- | --- |
| **1** | **`H8` 判据改为 `patch_pass`**（异步趟数） | 立刻让判据反映真实情况 | 低（探针侧一处） |
| **2** | **收敛轮询**：前 3s→1s 一次，或改成"仅在 `patch_req>0` 时继续" | `late_passes` 从 34 降到个位数 | 低（Kotlin 侧，`L6` 兜底仍在，只是频率降低） |
| 3 | 彻底改事件驱动（容器 patch 完成 → 通知 Kotlin） | 最干净 | 中（需要新接口） |

**推荐 1+2 一起做**：判据改对 + 轮询降频。轮询不要删（它是 `L6` 的兜底，删了会在"非 dlopen 通路"上漏）。

## 六、附：本轮探针结果

| 轮次 | 项数 | 结果 |
| --- | --- | --- |
| 首次（干净安装后） | 94 | ok=85 / skip=7 / fail=2（`N06`、`H8`）—— 首启症状 |
| 第二次（重启后） | 待采集 | — |

`sync_patch=10`、`sync_slow=0`、`sync_locked=0` 三轮一致 ⇒ **F1+F2 稳定工作**。
