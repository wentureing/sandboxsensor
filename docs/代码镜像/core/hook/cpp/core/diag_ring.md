# diag_ring.h —— 有界诊断记录缓冲（header-only）

> 代码：`core/hook/src/main/cpp/core/diag_ring.h`
> 抽取来源：2026-11-30 把 `native-hook.cpp` 里三处手写环形缓冲的**机制**收口（v148 网络事件 / FsRecord 文件操作 / JavaIo 最近记录）。
> 测试：`core/hook/src/test/cpp/diag_ring_test.cpp`（CI `cpp-core-test` 的 `/tmp/diag_ring_test`）

## 职责

**只回答一个问题：有界诊断记录怎么存、怎么保证"读者看不到写坏的条目"。**

- 负责：槽位分配（原子序号）、发布可见性（release/acquire）、一次性 drain 的已读位置、取模覆盖的序号；
- **不负责**：记录的字段语义（网络/文件/Java IO 各自的 struct 留在 `native-hook.cpp`）、
  日志格式化（`snprintf` 仍在各 JNI 导出里）、锁（`g_fs_recent_mu` / `g_java_io_recent_mu` 由调用方持有）、
  以及"要不要记录"的判断（`g_spoofed_package_name` 这类门控留在 hook 入口）。

**为什么存在**：三处缓冲的机制一模一样（固定容量 + 原子序号 + 可见性标志），但**淘汰策略不同**；
复制三份导致"改一处忘另两处"（同类问题已发生过：缺陷 #18 的双份常量表）。
收口后机制只有一份，策略差异显式化成两个类型。

## 函数

### `DropNewRing<T, Cap>` —— 满了丢新，一次性 drain（对应 v148 原实现）

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `reserve` | `int reserve()` | `head.fetch_add(1)`；返回 `-1` 表示已满（本次记录丢弃）。**head 继续增长**，与旧的 `head > Cap` 判 CAPPED 一致 |
| `slot` | `T& slot(int)` / `const T& slot(int) const` | 取槽。写入方必须在 `reserve` 与 `publish` 之间独占该槽 |
| `publish` | `void publish(int)` | `ready[i] = 1`（release）；越界忽略 |
| `ready` | `bool ready(int) const` | `ready[i] == 1`（acquire），读取侧用 |
| `head` / `drained` / `set_drained` | `int` | 读取侧推进"已读位置"；`set_drained` 是 release store |
| `capacity` | `static constexpr int` | 编译期容量 |
| `overflowed` | `bool` | `head > Cap`（是否发生过丢弃） |
| `reset` | `void reset()` | 清零 head/drained/全部 ready（容器重启或单测复用） |

### `OverwriteRing<T, Cap>` —— 取模覆盖，读取最近 N 条

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `next` | `T& next(int* out_seq)` | `seq.fetch_add(1)`，返回 `slots_[seq % Cap]`，`out_seq` 回填全局序号。**调用方持锁** |
| `seq` / `count` | `int` | 总写入次数 / 有效条数（`min(seq, Cap)`） |
| `at` | `const T& at(int) const` | 第 i 条（0 = 最旧）→ `slots_[i % Cap]` |
| `capacity` / `reset` | | 容量 / 序号归零 |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| 1 | `drain` 的遍历**没有**收进模板：原实现用 `continue`（跳过未 publish 的槽，但不阻塞推进），模板只提供 `head/drained/ready/set_drained` 原语 | **刻意**（必要） | 迁移后 `nativeDumpConnectProbe` 的循环体逐行不变；若把 break 塞进模板就会变成"遇到空槽停住"，与原语义不一致（`diag_ring_test` D4 固定了 continue 语义） |
| 2 | `OverwriteRing` 不自带锁 | **必要** | 现状 `g_fs_recent_mu` / `g_java_io_recent_mu` 由调用方持有；模板内加锁会在热路径新增锁（违反规则 21 红线 1） |
| 3 | 默认构造即 `reset()`（C++17 的 `std::atomic` 默认构造不初始化） | 必要 | 否则 `ready[]` 初值未定义，`ready(i)` 可能误判为真 |
| 4 | 与 AOSP/上游无对照关系 | — | 纯本项目实现，无上游来源 |

## 约束与坑

1. **`DropNewRing` 的 `reserve()` 必须在 `publish()` 之前完成槽内写入**，否则读取侧可能看到半写内容（`publish` 是 release，读者 acquire 后才可见）。
2. **`head` 会超过 `Cap`**（`reserve` 越界仍自增）。任何"用 `head` 当数组下标"的代码都是 bug —— 必须 `i < Cap` 同时判断（原实现即如此）。
3. `ready[]` 是 **per-slot 标志**而不是全局标志：这是原实现的设计（允许多写者乱序完成），不要"优化"成单个原子量。
4. **容量是编译期常量**（`Cap` 必须 > 0）；不允许运行时扩容（诊断缓冲一旦能分配就跟"热路径零分配"红线冲突）。
5. 头文件只依赖 `<atomic>`，不依赖 Android/JNI —— 这是它能在 `cpp-core-test` 里被 host g++ 编译的前提（**不要在模板里 include `<android/log.h>`**）。
6. `OverwriteRing::at()` 在 `count < Cap` 时只对 `[0, seq)` 有意义；读取方必须先判 `count()`。
7. **v148 通道的运行时路径在探针上不可观测**（2026-12-01 实测）：记录点被
   `g_spoofed_package_name == "com.greenpoint.android.mc10086.activity"` 门控（只服务 CM 客），
   探针 guest 永远不产生 `v148 connect-fail` / `gai-fail` / `CAPPED` 行。
   所以本次迁移的验证只能靠：host 向量（D1–D6）+ 逐行等价 + 真机 `all` 105 项不回归；
   **"日志里看不到 v148 行"不是回归。** 同理，`FsRecord`（`nativeGetFsRecent`）与
   `JavaIoRecord` 在探针侧有真实触发点，迁移它们时可以直接看 `debug-trace.log` 的对应行。

## 迁移进度（每迁移一处，行为必须不变）

| 通道 | 状态 | 位置 |
| --- | --- | --- |
| v148 connect / failed-DNS 事件（512） | ✅ 已迁移 | `g_v148_ring`（`hooked_connect` / `hooked_getaddrinfo` / `nativeDumpConnectProbe`） |
| `FsRecord` 文件操作（32） | ✅ 已迁移（2026-12-01） | `g_fs_recent_ring`（`fs_record` / `nativeGetFsRecent` / `nativeResetFsStats`）；`g_fs_recent_mu` 仍由调用方持有 |
| `JavaIoRecord` 最近 open/access（32） | ✅ 已迁移（2026-12-01） | `g_java_io_recent_ring`（`java_io_record` / `JavaIoHooks.nativeGetRecent` / `nativeClearRecent`）；`g_java_io_recent_mu` 仍由调用方持有 |
| PropTrace 名字表（384） | ⏳ 评估中（语义为"时间窗去重"，非纯 ring） | `g_pt_names` |

### JavaIoRecord 迁移的等价性（规则 10 对照）

| 项 | 迁移前 | 迁移后 | 是否等价 |
| --- | --- | --- | --- |
| 取槽 | `int seq = g_java_io_recent_seq.fetch_add(1); g_java_io_recent[seq % 32]` | `g_java_io_recent_ring.next(nullptr)`（内部同一 `fetch_add` + `% Cap`） | ✅ |
| 计数 | `g_java_io_recent_seq.load()` | `g_java_io_recent_ring.seq()` | ✅ |
| 读第 i 条 | `g_java_io_recent[i % 32]` | `g_java_io_recent_ring.at(i)` | ✅ |
| 清空 | `seq.store(0)` + `memset(数组, 0, sizeof)` | `reset()`（清 seq）+ 逐槽 `at(i) = JavaIoRecord{}`（等价全零） | ✅ **特意保留"连数据一起清零"**，因为原实现如此 |
| 输出文本 | `#%d %s err=%d flags=0x%x %s\n` | 一字未改 | ✅ |
| 锁 | 调用方 `g_java_io_recent_mu` | 不变 | ✅ |

### FsRecord 迁移的等价性（规则 10 对照）

| 项 | 迁移前 | 迁移后 | 是否等价 |
| --- | --- | --- | --- |
| 取槽 | `int seq = g_fs_recent_seq.fetch_add(1); FsRecord& r = g_fs_recent[seq % 32];` | `FsRecord& r = g_fs_recent_ring.next(nullptr);`（内部同一个 `fetch_add` + `% Cap`） | ✅ |
| 计数读取 | `int count = g_fs_recent_seq.load();` | `const int count = g_fs_recent_ring.seq();` | ✅ |
| 读第 i 条 | `g_fs_recent[i % 32]`（非 const 引用） | `g_fs_recent_ring.at(i)`（const 引用，只读） | ✅（仅收紧 const，无行为变化） |
| 清空 | `g_fs_recent_seq.store(0)`（不清数据） | `g_fs_recent_ring.reset()`（同样只清 seq） | ✅ |
| 锁 | 调用方 `g_fs_recent_mu` | 不变 | ✅ |
