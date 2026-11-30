# 变更计划：patch 崩溃双路线实验（A 防御诊断 / B 只 patch 刚加载的库）+ CI 并行

- 日期：2026-11-30
- 触发：`docs/输出/记录/记录-20261130-加载监视异步化真机验证.md` —— B′ 之后探针仍崩在
  `patch_thread_main → patch_newly_loaded_libraries → install_hooks_callback → patch_library_got+0x58c`
- 用户授权：**"分别尝试 A 版和 B 版，分别 CI；允许两个编译同时进行"**

## 一、目标

用**两条互相独立的容器分支**各跑一次 `build-container`，各自产物装到设备上验证，
从而**用判据而不是推理**决定哪条路线进入 main。

| 分支 | 内容 | 判据 |
| --- | --- | --- |
| `exp/patchA` | 保留"全量遍历"机制，给 `patch_library_got` 的 4 个 `d_ptr` 加归一化 + 合理性校验 + 诊断行 | 不崩 **且** 日志出现 `unrelocated` ⇒ 根因确认为"未重定位的 d_ptr" |
| `exp/patchB` | 取消 hook→全量遍历，只对**刚 dlopen 的那个库**做 patch（名字匹配）；全量遍历只留给 `nativeInit` / 白名单重评 | 不崩 + `probe-report.json` 出现 + `X1/X2/N03–N09` 有结果 |

两条分支都从容器 `32088b3` 拉出，**不合入 main**；胜出者再按规则 7/9 补镜像文档 + host 测试后合入。

## 二、影响范围

| # | 仓库 / 文件 | 类型 | 内容 |
| --- | --- | --- | --- |
| 1 | `ShitJumpingVM` @ `exp/patchA`：`core/hook/src/main/cpp/native-hook.cpp` | 修改 | `patch_library_got` 入口 4 处 `d_ptr` 归一化 + 合理性校验 + `patch skip: unrelocated` 诊断 |
| 2 | `ShitJumpingVM` @ `exp/patchB`：同文件 | 修改 | 新增 `g_pending_loads` 队列 + `request_patch_lib()`；三个 `hooked_*dlopen*` 改为登记库名；`patch_thread_main` 改为逐名 patch；新增 `patch_lib_by_name()` |
| 3 | `sandboxsensor`：`.github/workflows/container-build.yml` | 修改 | `concurrency.group` 纳入 `inputs.ref`（否则两个 run 同组互杀，见 §四） |
| 4 | `docs/输出/变更/20261130-patchA-patchB-双路线实验.md` | 新增 | 本文件 |

## 三、逐文件 diff 预览

### A（`exp/patchA`）

```diff
+// 未重定位的 d_ptr 仍是 ELF 文件内偏移（真机崩溃现场 d_ptr=0x9d98，fault=0x9da0）。
+// 归一化后再做合理性校验；两者都不成立就跳过该库并留诊断。
+static inline uintptr_t ns_fix_dyn_ptr(uintptr_t base, uintptr_t p) {
+    if (p == 0) return 0;
+    return (base != 0 && p < base) ? p + base : p;
+}
+static inline bool ns_dyn_ptr_ok(uintptr_t base, uintptr_t p) {
+    // 合法指针必须落在该库起始地址之上的 256MB 窗口内
+    return p != 0 && p >= base && (p - base) < (256ull << 20);
+}
+
 static bool patch_library_got(uintptr_t base_addr, const char* lib_name,
                                 const ElfW(Dyn)* dynamic,
                                 const char* only_symbol = nullptr) {
     if (dynamic == nullptr) return false;
+    int unreloc = 0;
     ...
         case DT_SYMTAB:
-            symtab = reinterpret_cast<const ElfW(Sym)*>(dyn->d_un.d_ptr);
+            symtab = reinterpret_cast<const ElfW(Sym)*>(
+                ns_fix_dyn_ptr(base_addr, dyn->d_un.d_ptr));
             break;
         case DT_STRTAB:
-            strtab = reinterpret_cast<const char*>(dyn->d_un.d_ptr);
+            strtab = reinterpret_cast<const char*>(
+                ns_fix_dyn_ptr(base_addr, dyn->d_un.d_ptr));
             break;
         case DT_JMPREL:
-            rel_plt = ...; rela_plt = ...;
+            rel_plt  = reinterpret_cast<const ElfW(Rel)*>(
+                ns_fix_dyn_ptr(base_addr, dyn->d_un.d_ptr));
+            rela_plt = reinterpret_cast<const ElfW(Rela)*>(
+                ns_fix_dyn_ptr(base_addr, dyn->d_un.d_ptr));
             break;
         case DT_RELA:
-            rela_dyn = reinterpret_cast<const ElfW(Rela)*>(dyn->d_un.d_ptr);
+            rela_dyn = reinterpret_cast<const ElfW(Rela)*>(
+                ns_fix_dyn_ptr(base_addr, dyn->d_un.d_ptr));
             break;
     }
+    // 诊断 + 拒绝：指针仍不合理说明既没重定位也不在候选窗口内
+    if (symtab != nullptr && !ns_dyn_ptr_ok(base_addr, (uintptr_t)symtab)) { symtab = nullptr; ++unreloc; }
+    if (strtab != nullptr && !ns_dyn_ptr_ok(base_addr, (uintptr_t)strtab)) { strtab = nullptr; ++unreloc; }
+    if (rela_plt != nullptr && !ns_dyn_ptr_ok(base_addr, (uintptr_t)rela_plt)) { rela_plt = nullptr; ++unreloc; }
+    if (rela_dyn != nullptr && !ns_dyn_ptr_ok(base_addr, (uintptr_t)rela_dyn)) { rela_dyn = nullptr; ++unreloc; }
+    if (unreloc > 0) {
+        char line[256];
+        snprintf(line, sizeof(line), "patch skip: unrelocated lib=%s base=%p n=%d\n",
+                 lib_name ? lib_name : "(null)", (void*)base_addr, unreloc);
+        ns_write_diag_line("/data/user/0/com.nextvm.app/files/hook-syms.log", line);
+    }
```

> 注意 `rel_plt`/`rela_plt` 现在都指向归一化后的地址；`rel_plt == nullptr` 的既有判空逻辑不变。

### B（`exp/patchB`）

```diff
-static void request_patch_pass() { ... }          // 保留（nativeInit 等处不用它，hook 不再调用）
+static std::mutex g_pending_mu;
+static std::vector<std::string> g_pending_names;   // 等待 patch 的库名（basename）
+
+/** hook 内调用：只登记"刚加载的库名"（O(1) 追加 + µs 级），不再请求全量遍历。 */
+static void request_patch_lib(const char* filename) {
+    if (filename == nullptr || filename[0] == '\0') return;
+    const char* slash = strrchr(filename, '/');
+    const char* base = slash ? slash + 1 : filename;
+    g_patch_requests.fetch_add(1, std::memory_order_relaxed);
+    {
+        std::lock_guard<std::mutex> lk(g_pending_mu);
+        if (g_pending_names.size() < 64) g_pending_names.emplace_back(base);
+    }
+    g_patch_req_cv.notify_one();
+}
+
+/** 只 patch 名字匹配的那一个库（不碰任何"别人的库"）。 */
+static bool patch_lib_by_name(const char* base_name) {
+    struct Ctx { const char* want; bool applied; bool found; } ctx{base_name, false, false};
+    dl_iterate_phdr([](struct dl_phdr_info* info, size_t, void* data) -> int {
+        Ctx* c = static_cast<Ctx*>(data);
+        if (info->dlpi_name == nullptr || info->dlpi_addr == 0) return 0;
+        const char* slash = strrchr(info->dlpi_name, '/');
+        const char* bn = slash ? slash + 1 : info->dlpi_name;
+        if (strcmp(bn, c->want) != 0) return 0;
+        if (g_patched_bases.count(info->dlpi_addr)) { c->found = true; return 1; }
+        const ElfW(Dyn)* dyn = nullptr;
+        for (int i = 0; i < info->dlpi_phnum; i++)
+            if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
+                dyn = reinterpret_cast<const ElfW(Dyn)*>(
+                    info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
+                break;
+            }
+        if (dyn != nullptr) {
+            c->applied = patch_library_got(info->dlpi_addr, info->dlpi_name, dyn);
+            g_native_stats.libs_patched.fetch_add(1, std::memory_order_relaxed);
+            if (c->applied || ns_lib_allow_configured()) g_patched_bases.insert(info->dlpi_addr);
+        }
+        c->found = true;
+        return 1;
+    }, &ctx);
+    return ctx.applied;
+}
```

`patch_thread_main` 改为：

```diff
-            if (!g_patch_dirty.exchange(false, std::memory_order_acq_rel)) continue;
+            std::vector<std::string> todo;
+            {
+                std::lock_guard<std::mutex> lk(g_pending_mu);
+                todo.swap(g_pending_names);
+            }
+            if (todo.empty()) continue;
+            std::lock_guard<std::mutex> patch_guard(g_patch_mutex);
+            for (const auto& n : todo) patch_lib_by_name(n.c_str());
```

三个 `hooked_*dlopen*` 里 `request_patch_pass()` → `request_patch_lib(filename)`；
图形栈例外保持（仍写 `load monitor skip graphics`）。

**保留不动**：`patch_newly_loaded_libraries()`（`nativeInit` 首趟 + `nativeSetLoadMonitor(true)` 补一趟）、
`repatch_loaded_libs()`（白名单下发后重评）、`install_hooks_callback`（供这两条路径使用）。

## 四、CI 并行：必须先改 concurrency（否则第二个 run 会把第一个取消）

现状（`container-build.yml:32-34`）：

```yaml
concurrency:
  group: container-${{ github.ref }}     # dispatch 时 github.ref = refs/heads/main（主仓库）
  cancel-in-progress: true
```

`inputs.ref`（容器分支）**不进 group** ⇒ `exp/patchA` 与 `exp/patchB` 两次 dispatch 落在**同一个 group**，
第二个 run 会取消第一个 —— 与"两个编译同时进行"直接冲突。改为：

```yaml
concurrency:
  group: container-${{ github.ref }}-${{ inputs.ref || 'main' }}
  cancel-in-progress: true
```

**副作用评估**（并行会共享哪些资源）：

| 共享资源 | 并行后果 | 处置 |
| --- | --- | --- |
| Release tag `apk-latest` | 两个 run 同时上传**不同文件名**的 asset | 可接受；若偶发 422 只让该 run 红，产物名不冲突 |
| Gradle / SDK / keystore cache | 保存是"先写者赢"，后者 skip | 只影响下次命中率，不影响产物 |
| 主仓库 `github.ref` 仍是 main | 两个 run 的 `github.ref` 相同，靠 `inputs.ref` 区分 | 已在 group 里加 `inputs.ref` |

> 顺带记录：这条改动**放宽了**"同 workflow 不许两个 run"的旧纪律，属于用户本轮明确授权的实验通道；
> 常规编译仍按"一次一个"执行。

## 五、风险

| # | 风险 | 等级 | 缓解 |
| --- | --- | --- | --- |
| R1 | A 的 256MB 窗口判据过糙，可能误拒合法库（把原本能 patch 的库拒掉 → `applied` 变化） | 中 | 诊断行带 `n=`，可与 `applied=2` 对照；判据是"不崩 + applied 仍=2" |
| R2 | B 用 basename 匹配，遇到同名不同路径的两个库会误配 | 低 | `g_patched_bases` 保证同 base 只 patch 一次；诊断里记命中库全路径 |
| R3 | B 里 `dl_iterate_phdr` 仍在异步线程跑（1 次遍历），理论上仍可看到半就绪库 | 中 | B 也带 A 的归一化校验（B 分支同样包含 A 的 helper） |
| R4 | 两分支并行构建打满 CI 并发 | 低 | 只有两条 build-container |
| R5 | 探针产物不变（`edf2dbe`），若 A/B 都失败需回到 C（`loadMonitor=0`）止血 | 低 | 记录里已备 C 方案 |

## 六、回退

```powershell
# 容器：实验分支不合入 main，回退 = 什么都不做（main 仍是 32088b3）
git -C _ref/ShitJumpingVM push origin --delete exp/patchA exp/patchB   # 需要时
# 主仓库：concurrency 改动单独一个提交，回退用
git revert <sha>   # 或把 group 改回 container-${{ github.ref }}
# 设备：重装旧产物
node tools/release/gh-api.mjs --asset container-baseline-v150-32088b3.apk dist\c-32088b3.apk
adb -s 10AFA8169Z0039G install -r -t dist\c-32088b3.apk
```

## 七、验证方法

| 阶段 | 命令 | 判据 |
| --- | --- | --- |
| 静态（两分支各跑） | `node tools/lint/kotlin-lint.mjs core/hook/src/main/cpp` + `node tools/tmp/paren-check.mjs`（C++ 括号） | 退出码 0 |
| CI | 两条按 `ref=exp/patchA` / `ref=exp/patchB` 并行 dispatch | 两 run 都 success，产物名 `container-exp_patchA-<sha>.apk` / `container-exp_patchB-<sha>.apk` |
| 真机 A | `install -r` → 重启容器 → 重导探针 → 起 `ProbeActivity` | 不崩 + `hook-syms.log` 有 `patch skip: unrelocated` + `probe-report.json` 出现 |
| 真机 B | 同上 | 不崩 + `probe-report.json` 出现 + `X1/X2/N03–N09` 有结果 + via 主页正常 |

> 判定仍然**只读 `run-as` 下的文件**（不用 logcat）；容器固定等 10–12s，guest 只等 golden。

## 实际变更

（完整 diff 见同目录 `20261130-patchA-patchB-双路线实验.actual.diff`）

| 项 | 计划 | 实际 | 差异原因 |
| --- | --- | --- | --- |
| `exp/patchA` | `d_ptr` 归一化 + 256MB 窗口 + 诊断 | **一致**（commit `29b40c6`，+50/-5） | — |
| `exp/patchB` | 只 patch 刚加载的库 | **一致**（commit `8b1fb80`，+90/-21） | — |
| B 是否带 A 的防御 | 计划 §五 R3 写"B 也带 A 的校验" | **实际不带**（保持单一变量） | 若 B 也加 A 的归一化，就无法区分"是遍历范围还是 d_ptr 假设"救的；两个分支保持各自唯一变量，才能用判据反推根因 |
| B 的 `request_patch_pass` | 计划写"保留" | **实际删除**（连同 `g_patch_dirty`） | hook 不再触发全量 pass，保留会变成"永不消费的 dirty"且触发 `-Wunused-function`；全量遍历只留给 `nativeInit` 首趟与 `whiteList` 重评（`patch_newly_loaded_libraries` 仍有 3 处非线程调用） |
| CI 并发 | group 纳入 `inputs.ref` | **一致**（`37ddd79`） | 实测两个 run（`46387957779` / `46387965224`）同时 `in_progress`，未互相取消 |

**静态检查**：两分支 `tools/tmp/paren-check.mjs` 均 `✓ 平衡`（A：`()`4572 `{}`1132 `[]`526；B：`4582/1137/530`）。

**CI**：`ref=exp/patchA` → run `46387957779`；`ref=exp/patchB` → run `46387965224`（均 `workflow_dispatch`，`head_sha=37ddd79`）。
产物名按容器 sha 命名：`container-exp_patchA-29b40c6.apk` / `container-exp_patchB-8b1fb80.apk`。

