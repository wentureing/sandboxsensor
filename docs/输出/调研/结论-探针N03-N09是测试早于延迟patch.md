# 结论：探针 N03–N09 全红是"测试早于延迟 patch"（2026-11-29）

## 一、A（符号诊断）给出的确定结论

`hook-syms.log`（新诊断通道）实测：

```
patch syms: applied=12 lib=/data/app/~~VmK8x2==/com.sandbox.probe-VmK8x2==/lib/arm64/libprobe.so
syms=[open,stat,access,fopen,mkdirat,openat,syscall,mkdir,rename,unlink,__system_property_get,dl_iterate_phdr]
```

| 结论 | 证据 |
| --- | --- |
| **hook 目标符号全部打上** | `open`/`stat`/`access`/`fopen`/`openat` 都在 12 个槽里 |
| **`applied=1 slots=12` 与符号清单一致** | 说明 `patch_library_got` 工作正常 |

⇒ **`N03–N09` 失败与"hook 没打上"无关。**

## 二、真因：**测试早于 patch 4.3 秒**

| 事件 | 时间（设备本地） | 说明 |
| --- | --- | --- |
| `hook stats`（+0s） | 16:35:08.248 | `applied=0`（此时 `libprobe.so` 未 patch） |
| `hook stats`（+0s，第二次） | 16:35:16.172 | 仍 `applied=0` |
| **`probe-report.json` 生成** | **16:35:16.922** | **native 测试（N03–N09）已经跑完** |
| **`hook stats(+5s)` `applied=1`** | **16:35:21.185** | **`libprobe.so` 到这时才被延迟 patch** |

**差 4.263 秒** ⇒ 探针跑 native 测试时 `hooked_open` 还没装 ⇒ 路径不翻译 ⇒ `ENOENT`。

### 2.1 为什么 `libprobe.so` 是"延迟 patch"

- `nativeInit` 执行时，`libprobe.so` **还没被 `System.loadLibrary` 加载**；
- 兜底靠 `nativePatchNewlyLoaded`（bind 后 +5s 的 late pass）→ 这是已知缺陷 **L6**（"运行期加载库不 patch"）；
- 本次是 L6 的**首次量化证据**：延迟约 **4.3 秒**。

### 2.2 这也解释了"trace 里看不到 N03"

不是过滤条件的问题（虽然那次同时把过滤放宽到了 `/data/data/`、`/data/user/`、`libprobe`），
而是 **`hooked_open` 在那 4.3 秒里根本没被调用** ⇒ 没有可记录的调用。

## 三、修复方向

| # | 侧 | 动作 | 评价 |
| --- | --- | --- | --- |
| **1** | **探针** | native 测试前**主动触发 patch 并等待**：调一次 `nativePatchNewlyLoaded()`，再轮询 `hook stats` 的 `applied` 直到 >0（上限 3s），然后才跑 N03–N09 | **推荐**：无需改容器、风险最小、直接消除时序 |
| 2 | 容器 | 在 `System.loadLibrary` 之后**立即** patch 新库（hook `dlopen` 的返回点，或在 `nativeInit` 后再触发一次） | 收益更大（所有 app 的 native 库都受益），但触碰加载链，需回归 |
| 3 | 容器 | `nativePatchNewlyLoaded` 的触发从 +5s 提前到 bind 后立即 | 折中，需确认库此时已加载 |

## 四、附带结论（对之前判断的修正）

| 之前的判断 | 现在的事实 |
| --- | --- |
| "`N03–N09` 说明 hook 支持不足" | ❌ **hook 全打上了**；是时序 |
| "trace 里没有 N03 ⇒ 过滤把路径滤掉了" | ❌ **过滤已放宽**；真正原因是那 4.3 秒里 hook 未生效 |
| "`Path redirect:` 日志能证明 native 有规则" | ❌ 那条日志来自 `dumpPathRedirections`，**只打印 Kotlin 侧**；native 侧规则数现在由 `hook stats` 的 `rules=` 字段给出 |

## 五、待办（都不是本轮阻塞项）

| 待办 | 说明 |
| --- | --- |
| **`interesting` 过滤改为"默认 + 运行时配置"** | 用户建议：避免每次调过滤都要重编译。计划：`debug.nextvm.traceMatch`（CSV 子串）+ 默认内置若干；`ns_trace_libc_call` 读该属性（带缓存） |
| 探针侧"等 patch"逻辑 | 见 §3 方案 1 |
| `rules=` 字段真机验证 | 本次产物已含该字段，但需在一次**正常**运行里读 `hook stats` 确认非 0 |
