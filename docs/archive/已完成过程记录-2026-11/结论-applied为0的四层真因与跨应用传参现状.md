# 结论：`applied=0` 的四层真因 + 跨应用参数传递现状（2026-11-29）

---

## 一、`applied=0` 的完整因果链（四层，逐层排除）

> 关键前提：`applied` 是 **GOT 槽实际被替换的个数**。`applied=0` 意味着"这次 pass 里一个槽都没打上"。

### 第 0 层：那个**时刻**的 `applied=0` 是**正常**的

| 事实 | 证据 |
| --- | --- |
| `initNativeHooks` 在 `NextVmApplication.onCreate`（guest 进程**极早期**）执行 | `debug-trace.log`：`initNativeHooks enter proc=com.nextvm.app:p0` |
| 探针的 `libprobe.so` 由 `NativeProbe` 的 static 块 `System.loadLibrary("probe")` 加载，**晚于** `Application.onCreate` | `NativeProbe.java:7` |
| 首趟 `dl_iterate_phdr` 此时只能看到**系统库**（`libs=415 patched=411 skipped_syslib=404`） | `hook stats`：`applied=0 skipped_syslib=404` |
| 系统库默认不 patch（`NS_HOOK_SYSTEM_LIBS=0`） | `lib_filter` 第 4 类判据 |

⇒ **首趟 `applied=0` 完全符合设计**（此时没有可 patch 的 app 库）。

### 第 1 层：**本该由 M1 接住后续加载，但 M1 从未生效**（我引入的实现 bug）

链路本应是：

```
libprobe.so 被 System.loadLibrary 加载
  → Runtime.nativeLoad                    [libart.so]
    → android_dlopen_ext                  [libart.so 的 PLT 槽 ← M1 在这里打槽]
      → hooked_android_dlopen_ext()
          → real_android_dlopen_ext()     （真实加载）
          → patch_newly_loaded_libraries() ← 应该在这里把 libprobe.so 打上
```

**实际发生**：

| 步骤 | 事实 |
| --- | --- |
| `patch_library_got` 处理 `libart.so` | `classify_lib("/apex/com.android.art/lib64/libart.so")` → `kSystemLib` + `kSkip` |
| 库级判定处 | `if (!ns_open_diag_enabled() && !ns_lib_allow_hit(lib_name)) return false;` ⇒ **直接返回** |
| 后果 | **走不到符号循环** ⇒ `classify_load_monitor` 的放行**永远不被求值** ⇒ `libart.so` 的 `android_dlopen_ext` 槽**没打上** |
| 连锁 | `libprobe.so` 的加载走**真实** `android_dlopen_ext` ⇒ 我们的 hook 不被调用 ⇒ `patch_newly_loaded_libraries()` 未触发 ⇒ **`applied` 一直是 0** |

**⇒ 这就是 `applied=0` 的真因（第 1 层），是我在实现"加载监视"时漏掉的库级短路。**

**已修**（容器 `144cdcd`）：

```cpp
if (verdict.decision == kSkip) {
    const bool monitor_lib = g_load_monitor.load(...) &&
                             libfilter::is_load_monitor_lib(lib_name);
    if (monitor_lib && reason != kGraphicsStack && reason != kContainerSelf) {
        // 继续：循环内只放行名单内那 1 个符号
    } else {
        if (!ns_open_diag_enabled() && !ns_lib_allow_hit(lib_name)) return false;
        if (reason != kSystemLib) return false;
    }
}
```

**同批修的第二个 bug**：`if (rel_plt == nullptr && rela_plt == nullptr) return false;` 未计入 `rela_dyn`
⇒ 只有 `.rela.dyn` 的库会被提前 return（影响 GAP-2 的修复效果）。

### 第 2 层：`hook-syms.log` 也不存在 —— **与第 1 层一致，不是独立问题**

`hook-syms.log` 只在 `patch_library_got` 里 `applied_here > 0` 时写。
既然无任何库被 patch ⇒ 文件不生成 ⇒ **一致的推论，不是新故障**。

### 第 3 层：定时补偿也没能救回来（**待确认**）

| 观察 | 含义 |
| --- | --- |
| `debug-trace.log` 里 `hook stats` 只有 **3 条裸行**（`hook stats: libs=415 … applied=0`） | 这 3 条来自 **`VirtualApplicationManager:241/:339`**（bind 时的打点），**不是** `GuestDiagnosticsRegistration` |
| **没有 `hook stats(+5s)` / `(+20s)`** | `GuestDiagnosticsRegistration` 的定时线程**没有打日志** |

**两种可能**（需下一步定位，本轮未结论）：

| 可能 | 判据 |
| --- | --- |
| (a) 我改成"自适应轮询"后线程内抛异常，被 `catch (_: Throwable) {}` 吞掉 | 在 `catch` 里加 `DebugTrace.event("native", "poller error: …")` |
| (b) 该线程在此实例里根本没启动 | 查 `GuestDiagnosticsRegistration` 的注册条件（`LifecycleRecorder.install` 之后） |

**注意**：即使 (a)/(b) 成立，也只是"少了一次补偿"；**根因仍是第 1 层**（若 M1 生效，`applied` 会在 `libprobe.so` 加载时就 >0，无需等定时补偿）。

### 第 4 层：`initNativeHooks` 的 `enter` 出现 3 次 —— **不是失败**

```
[1795962247941] initNativeHooks enter proc=com.nextvm.app:p0
[1795962255387] initNativeHooks enter proc=com.nextvm.app:p0
[1795962258584] initNativeHooks enter proc=com.nextvm.app:p0
[NativeHook] Native hook bridge initialized (java=true, native=true)   ×3
```

| 事实 | 说明 |
| --- | --- |
| 每次都打 `Native hook bridge initialized (java=true, native=true)` | **三次都成功了**，不是失败重试 |
| `initialized` 只在 `cleanup()` 里重置（`NativeHookBridge.kt:844`） | 同一进程内不应重复进入 |
| ⇒ 3 次来自 **3 个不同的 guest 进程** | 每次 `LAUNCH_ACTIVITY`（含 fallback 重试 / `X1` 的 startActivity）都会拉起一次 |

**⇒ 这一层与 `applied=0` 无关**，但说明**同一轮测试里 guest 进程被拉起了 3 次**（其中一次是 `X1` 的副作用，已修）。

---

## 二、一张图收束

```
NextVmApplication.onCreate（guest 极早）
  └─ initNativeHooks → nativeInit → 首趟 dl_iterate_phdr
        └─ 只有系统库 + NS_HOOK_SYSTEM_LIBS=0 ⇒ applied=0          ← 第 0 层（正常）
        └─ 本该打 libart.android_dlopen_ext（M1）
              └─ ✗ 被 classify_lib 的库级 return false 短路          ← 第 1 层（真因，已修）
                   └─ 后续 libprobe.so 加载不被感知
                        └─ patch_newly_loaded_libraries 未触发
                              └─ applied 永远 0
                                   └─ hook-syms.log 不生成          ← 第 2 层（推论）
                                   └─ 定时补偿也没打日志（待查）     ← 第 3 层
```

---

## 三、跨应用**参数传递**：机制支持，但有两条会丢 extras 的兜底分支

### 3.1 常规 startActivity 路径：**保留 extras**

| 环节 | 行为 |
| --- | --- |
| 改写为 stub Intent | 保留原 `Intent`，只替换 component 并追加容器元数据（`_nextvm_target_pkg` / `_nextvm_target_activity` / `_nextvm_instance_id` 等，见 `ProcessSlot.kt:41` `VirtualIntentExtras`） |
| 转发前清洗 | `IntentParcelSanitizer.sanitize()`：`Intent(intent)` **复制**（extras 保留），只删除**确证已回收的 Bitmap** |
| v146 规则 | **读不到的 key 一律保留**（注释原文："unreadable here is NOT proven dangerous — keep the key's raw parcel bytes"） |

**历史事故（已修）**：v145 曾把 `AUTHENTICATION_REQ_KEY` 误删 → 响应方 pre-fill 失效（电话号码场景）。
v146 把规则改成"只删确证危险值"（`IntentParcelSanitizer.kt:19-28` 有完整记录）。

### 3.2 两条**会丢全部 extras** 的兜底分支

| 分支 | 位置 | 触发条件 | 后果 |
| --- | --- | --- | --- |
| **extras 不可读** | `IntentParcelSanitizer.kt:44-47` | `copy.extras` 抛异常（malformed/lazy Bundle） | `copy.replaceExtras(null)` ⇒ **业务参数全丢**（但避免 crash） |
| **bindService `has extras` SecurityException** | `ActivityManagerProxy.kt:868-874` | AMS 抛 `SecurityException: … has extras` | `strippedIntent = Intent()` 只设 component ⇒ **extras 全丢** |

**两条都是"防崩溃/防安全异常"的兜底**，不是常规路径；但**一旦触发，接收方拿不到任何业务参数**。

### 3.3 探针 `X1.cross_guest_start`：**完全没有测参数传递**

```java
Intent i = new Intent();
i.setClassName(target, targetAct);       // 只有 component
i.addFlags(FLAG_ACTIVITY_NEW_TASK);      // 没有 putExtra
ctx.startActivity(i);
```

⇒ **当前"跨应用调查"只验证"能否派发"，不验证"参数能否到达"**。

**结论：要说"跨应用能传参"，现在**没有证据**。** 需要补：`X1` 加 `putExtra` + 目标侧能读回（目标侧需要是被测 guest 的某个 Activity，或用一个自建的 echo Activity）。

---

## 四、下一步（按本结论）

| 优先 | 动作 | 判据 |
| --- | --- | --- |
| **P1** | 重编容器（含 `144cdcd`）并验证 `applied>0` 在 `libprobe.so` 加载后立即出现 | `hook-syms.log` 出现 `lib=…/libart.so syms=[android_dlopen_ext]` + `libprobe.so` 那行 |
| **P2** | 定位第 3 层（定时补偿为何没打日志）：在 `catch` 里加 `DebugTrace.event` | `checks.log` 出现 `poller error: …` 或 `hook stats(+5s)` |
| **P3** | `X1` 增加参数透传验证（需自建 echo 目标或复用探针另一个 Activity） | 目标侧能读回探针写入的 extra |
| P4 | 登记 3.2 的两条丢 extras 分支为**已知偏差**（各自附触发条件与影响） | 写进 `docs/现状/README.md` |
