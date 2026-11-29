> ⚠️ **部分结论已被修正（2026-11-29）**：本文件把 `__builtin___clear_cache` 列为 GAP-1，
> 后续取证（GCC 文档 + 社区手册 "no cache flush"）证明 **GOT patch 不需要清指令缓存**；
> 真正的缺口是**内存屏障**。以 `评估-待补缺陷的官方性与性能影响.md` 为准。
# 研判：三个修复方向 + xHook/技术社区对照（2026-11-29）

- 背景：探针 `N03–N09` 全红，已定位为"测试早于延迟 patch 4.3s"（见 `结论-探针N03-N09是测试早于延迟patch.md`）。
- 本文研判三个候选修复方向，并用技术社区（xHook / bhook / VirtualApp）的权威实现做对照，**发现我们另有两处实现缺口**。

---

## 一、三个候选方向的研判

### 方向 1：探针侧"等 patch 完成再测"（推荐做）

| 维度 | 评价 |
| --- | --- |
| 有效性 | ✅ 直接消除 4.3s 窗口；`N03–N09` 应立刻转绿 |
| 风险 | 极低（只改探针：调 `nativePatchNewlyLoaded()` + 轮询 `hook stats` 的 `applied>0`，上限 3s） |
| 覆盖 | 只覆盖"探针自身的测试确定性"，**不解决真实 app 的同类窗口** |
| 代价 | 0.2 人日 |
| 结论 | **做**（作为"测试可信"的前提） |

### 方向 2：容器侧"`dlopen` 返回后立即 patch 新库"

**关键发现：这条路已经实现了。** 现有代码：

```cpp
static void* hooked_dlopen(const char* filename, int flags) {
    void* handle = real_dlopen != nullptr ? real_dlopen(filename, flags) : nullptr;
    if (handle != nullptr) {
        patch_newly_loaded_libraries();   // ← 已经是"加载即 patch"
    }
    return handle;
}
```
`hooked_android_dlopen_ext` 同形（`System.loadLibrary` 走这个入口）。

| 维度 | 评价 |
| --- | --- |
| 有效性 | ✅ 对**后续加载**的库有效（这正是它该做的） |
| 局限 | ❌ **对"承载 hook 的库自身"天然无效**：`libprobe.so` 必须先加载，才能调 `nativeInit` ⇒ **循环依赖**，只能靠 late pass |
| 代价 | 已完成 |
| 结论 | **不需新增**；但要补两个社区指出的缺口（见 §三） |

### 方向 3：把 late pass 从 +5s 提前

| 维度 | 评价 |
| --- | --- |
| 有效性 | 🟡 可能缩短窗口，但**根因不是"5s 太长"**，而是"`nativeInit` 那一趟为什么没 patch 到 `libprobe.so`" |
| 风险 | 中：提前触发时库可能仍未加载完，白跑一趟 |
| 代价 | 0.2 人日 |
| 结论 | **暂不做**；先把 §三 的两个缺口补上再判断（它们可能才是"patch 后仍不翻译"的原因） |

---

## 二、技术社区对照（xHook 官方文档）

来源：[Android PLT hook 概述（爱奇艺 xHook）](https://github.com/iqiyi/xHook/blob/master/docs/overview/android_plt_hook_overview.zh-CN.md)

xHook 给出的**完整 hook 流程**（原文步骤）：

1. 读 maps，获取 ELF 内存首地址；
2. 验证 ELF 头；
3. 从 PHT 找 `PT_LOAD`（offset=0）算**基地址 = p0 − p1**（p0 为 maps 中 offset=0 行的 start，p1 为第一个 `PT_LOAD` 的 `p_vaddr`）；
4. 从 `PT_DYNAMIC` 拿 `.dynamic`，再取各 section 地址；
5. 在 `.dynstr` 里找目标符号 index；
6. **遍历所有 `.relxxx`（`.rel.plt`、`.rela.plt`、`.rel.dyn`、`.rela.dyn`、`.rel.android`、`.rela.android`）**，匹配 symbol index+type 后执行替换；
7. 每次替换：读 maps 确认权限 → `mprotect` 可写 → 保存旧值 → 替换 → 恢复权限 → **`__builtin___clear_cache` 清指令缓存**。

**另外两条重要经验**：

- **`.rel.dyn` 与全局函数指针**：通过**全局函数指针**调用外部函数的引用在 `.rel.dyn`/`.rela.dyn` 里，**不在 `.rel.plt`**；只 patch `.rel.plt` 会漏掉这类调用。
- **SFP（段错误保护）**：hook 过程可能因 ROM 未公开的写保护而偶发 SIGSEGV；xHook 用 `sigsetjmp/siglongjmp` + 全局 flag 包住危险区域。

---

## 三、对照后发现我们**缺两步**（这才是本轮最有价值的发现）

| # | 缺口 | 现状 | 影响 | 对照依据 |
| --- | --- | --- | --- | --- |
| **GAP-1** | **patch 后没有 `__builtin___clear_cache`** | `patch_got_entry` 里 `*got_addr = new_func;` 之后**直接恢复权限返回**（全文无 `clear_cache`） | ARM 上可能"GOT 改了但 CPU 仍用旧地址" ⇒ **`applied` 增加但行为不生效** | xHook 步骤 7 明确要求 |
| **GAP-2** | **只遍历 `DT_JMPREL`（`.rela.plt`），未遍历 `DT_RELA`（`.rela.dyn`）** | `patch_library_got` 的 dynamic 解析只处理 `DT_SYMTAB/DT_STRTAB/DT_JMPREL/DT_PLTRELSZ/DT_PLTREL` | **通过全局函数指针做的调用完全漏 patch** ⇒ 部分 I/O 不翻译 | xHook 步骤 6 要求遍历所有 `.relxxx` |

### 3.1 为什么这两条可能才是"patch 了却不翻译"的真因

`hook-syms.log` 已证明 `open` 落在 `.rela.plt` 的槽里（12 个槽含 `open`）。但：

- 若 `libprobe.so` 的 `open` 调用**用的是全局函数指针**（`.rela.dyn`），那 12 个槽里那个 `.rela.plt` 槽**不会被实际使用**；
- 若 GOT 改了但**未清 icache**，ARM 上可能出现"读到旧指针"。

这两条都能解释"`applied=12` 但 `N03` 仍 ENOENT"，**且与"4.3s 时序"是两个独立原因**（一个时间维度、一个通路维度）。

### 3.2 验证方法（下一步，无需改探针）

给 `patch_library_got` 增加一条诊断：**分别统计 `.rela.plt` 与 `.rela.dyn` 各自打上的槽数**，
写进 `hook-syms.log`：

```
patch syms: applied=12 jmprel=12 rela_dyn=0 lib=... syms=[...]
```

若 `rela_dyn>0`，说明我们确实漏了；若 `jmprel=12 rela_dyn=0`，则 GAP-2 在 `libprobe.so` 上不成立（但对其他库仍可能成立）。

---

## 四、结论与执行建议

| 优先级 | 动作 | 依据 | 代价 |
| --- | --- | --- | --- |
| **P1** | **GAP-1：补 `__builtin___clear_cache`** | xHook 明确要求；我们全文缺失 | 0.1 人日 |
| **P1** | **GAP-2：补 `.rela.dyn`（DT_RELA）遍历** | xHook 明确要求；影响"全局函数指针"调用 | 0.5 人日 |
| **P2** | 方向 1：探针"等 patch" | 消除 4.3s 测试窗口 | 0.2 人日 |
| **P3** | 给 `hook-syms.log` 加 `jmprel=`/`rela_dyn=` 分项 | 验证 GAP-2 是否真实影响 | 0.1 人日 |
| 暂不做 | 方向 3（+5s 提前） | 根因不在此 | — |

**三者合起来约 0.9 人日，一次编译即可全部验证。**

---

## 五、一句话结论

> **三个方向里只有方向 1 需要新做（且是治标）；方向 2 早已实现；方向 3 优先级最低。
> 但对照 xHook 后发现我们真正缺的是"清指令缓存"和"遍历 `.rela.dyn`"这两步 ——
> 它们可能导致"patch 成功但行为不生效"，与 4.3s 时序是两个独立病因。**
