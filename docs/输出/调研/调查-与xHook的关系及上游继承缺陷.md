# 调查：我们与 xHook 的关系、以及"fork 之前"的继承缺陷（2026-11-29）

- 触发问题：①我们项目和 xHook 什么关系；②hook 执行流程是否源于"fork 之前"的缺陷。
- 结论先行：
  1. **与 xHook 无任何代码依赖** —— `xhook` 这个词在我们仓库里**只出现在"反检测要隐藏的框架名"列表**里；
  2. **两个关键缺口（`clear_cache`、`.rela.dyn`）确实继承自上游 NEXTVM 的初始版本**；
  3. 反过来，**"加载即 patch"（dlopen 后）是我们后加的**，上游没有 —— 这部分缺陷我们已经修了。

---

## 一、与 xHook 的关系：**零依赖，只是"被检测名单"里的一个词**

全仓库 `xhook` 只有 3 处命中，全部是**反检测的字符串常量**：

| 位置 | 内容 |
| --- | --- |
| `core/hook/src/main/cpp/core/path_spoof.cpp:85` | `kHiddenKeywords[] = {"nextvm", "lsplant", "dobby", "bhook", "xhook", "substrate", "xposed"}` |
| `core/hook/src/main/cpp/native-hook.cpp:3246` | seccomp maps 过滤的 `kHidden[]`（同名单） |
| `core/hook/src/main/java/.../NativeHookBridge.kt:967` | 同一名单的 Kotlin 侧副本 |

**用途**：把 `/proc/self/maps` 里含这些关键字的行**隐藏掉**（防止 guest 通过 maps 看到 hook 框架的痕迹）。
**含义**：**xHook 是被我们"当成可疑框架"来过滤的**，不是我们用的库。

**实现血缘**：

| 项 | 事实 |
| --- | --- |
| 上游 | `7cdcf01`（2026-03-07）**"Initial release: NEXTVM Android Virtual Environment Engine"** |
| 我们的 PLT hook | **自研/上游自研**：`dl_iterate_phdr` + 手写 `PT_DYNAMIC` 解析 + `mprotect` + 改 GOT，**不是 xHook 的 API**（无 `xhook_register` / `xhook_refresh`） |
| 与 xHook 的关系 | **同类实现**（都做 PLT hook），我们是**简化版自研**；xHook 是本项目的**技术参照物**，不是依赖 |

---

## 二、"fork 之前"的缺陷：**确实继承自上游**

对照 `git show 7cdcf01:core/hook/src/main/cpp/native-hook.cpp`（39 766 B，上游初始版本）：

### 2.1 三方能力对照表（xHook / 上游 / 我们）

| 能力 | xHook（产品级） | 上游 NEXTVM | 我们（当前） | 判定 |
| --- | --- | --- | --- | --- |
| ELF 解析（读内存） | ✓ | ✓ | ✓ | — |
| 基地址来源 | maps + `PT_LOAD` 计算（`p0 − p1`） | `dl_iterate_phdr` 的 `dlpi_addr` | 同上游 | 我们的更直接 |
| 遍历 `.rela.plt`（`DT_JMPREL`） | ✓ | ✓ | ✓ | — |
| **遍历 `.rela.dyn`（`DT_RELA`）** | ✓ | **✗ 只做 `use_rela` 判断，不遍历 reladyn** | **✗ 同上游** | **继承缺陷** |
| **`__builtin___clear_cache`** | ✓（步骤 7 明确要求） | **✗ 零命中** | **✗ 零命中** | **继承缺陷** |
| **SFP（`sigsetjmp`/`siglongjmp`）** | ✓ | ✗（用 `is_address_readable` 预检替代） | ✗（同上，`mincore` 15 处预检） | 两边都缺 |
| **加载即 patch（dlopen 后）** | 需手动 `xhook_refresh` | **✗ 零命中（没有 `hooked_dlopen`）** | **✓ 有**（`hooked_dlopen` 3 处 + `patch_newly_loaded_libraries` 6 处） | **我们已修** |
| hook 符号数 | 按需 | **8** | **27** | 我们扩了 |
| 关闭/清理 | ✓ | — | ✓ | — |

### 2.2 直接证据（命令可复现）

```powershell
git -C _ref/ShitJumpingVM show 7cdcf01:core/hook/src/main/cpp/native-hook.cpp > upstream-hook.cpp

# 上游
Select-String upstream-hook.cpp -Pattern 'clear_cache'          # 0 命中
Select-String upstream-hook.cpp -Pattern 'DT_RELA'              # 1 命中（仅 use_rela 判断）
Select-String upstream-hook.cpp -Pattern 'hooked_dlopen'        # 0 命中
Select-String upstream-hook.cpp -Pattern 'patch_newly_loaded'   # 0 命中
# hook 符号数 = 8

# 我们当前
Select-String native-hook.cpp -Pattern 'clear_cache'            # 0 命中  ← 仍未修
Select-String native-hook.cpp -Pattern 'hooked_dlopen'          # 3 命中  ← 我们加的
Select-String native-hook.cpp -Pattern 'patch_newly_loaded'     # 6 命中  ← 我们加的
```

⇒ **"fork 之前就有"的缺陷是 `clear_cache` 与 `.rela.dyn` 两项**；
而"运行期加载库不 patch"（L6）**是我们自己引入/暴露的**，因为上游根本没有 dlopen hook。

---

## 三、这两个继承缺陷会造成什么（为什么现在才暴露）

| 缺陷 | 何时暴露 | 为什么以前没发现 |
| --- | --- | --- |
| **缺 `clear_cache`** | 当 patch 后立即有调用，且 ARM 指令/数据缓存未同步时 | 之前 hook 的库（app 的 `.so`）多在 patch 很早、调用很晚；`libprobe.so` 是"patch 后立刻被调用"的极端场景 |
| **缺 `.rela.dyn`** | 当目标库**用全局函数指针**调 `open`（而非直接调用） | 大多数库用直接调用（`.rela.plt`）；`libprobe.so` 的 173 个 PLT 符号里 `open` 在，但**可能同时存在 `.rela.dyn` 引用** |

**两者都能产生"`applied` 增加但行为不生效"** —— 这正是目前 `N03–N09` 的矛盾形态
（`applied=12` 且 `hook-syms.log` 显示 `open` 在 12 槽里，但 `open` 仍 ENOENT）。

---

## 四、结论

| 问题 | 答案 |
| --- | --- |
| **我们与 xHook 什么关系** | **零代码依赖**。xHook 只出现在"反检测隐藏名单"里（`"nextvm","lsplant","dobby","bhook","xhook","substrate","xposed"`）。我们的 PLT hook 是**上游 NEXTVM 自研的简化实现**，xHook 是**技术参照物** |
| **是否源于 fork 之前的缺陷** | **是**。`clear_cache` 与 `.rela.dyn` 两项**在上游 `7cdcf01` 就缺失**，我们 fork 时继承，至今未补 |
| **哪些是我们自己加的** | `hooked_dlopen` / `patch_newly_loaded_libraries`（加载即 patch）、符号数 8→27、路径重定向与诊断体系 —— 这些是"在继承基础上做的增强" |
| **哪些两边都没有** | **SFP 段错误保护**（xHook 有，上游/我们都没有；我们用 `mincore` 预检替代，不等价） |

---

## 五、修复建议（承接 `研判-三个修复方向与xHook对照.md` 的 P1）

| # | 动作 | 依据 | 代价 |
| --- | --- | --- | --- |
| 1 | `patch_got_entry` 末尾补 **`__builtin___clear_cache(page_start, page_start+page_size)`** | xHook 步骤 7 | 0.1 人日 |
| 2 | `patch_library_got` 增加 **`DT_RELA`/`DT_RELASZ` 遍历**（`.rela.dyn`），与现有 `DT_JMPREL` 分支共用打槽逻辑 | xHook 步骤 6 | 0.5 人日 |
| 3 | `hook-syms.log` 增加 `jmprel=<n> rela_dyn=<n>` 分项 | 验证缺陷 2 是否真实影响 `libprobe` | 0.1 人日 |
| 4 | （可选，风险较高）引入 SFP：`sigsetjmp` 包住危险区 | xHook FAQ | 0.5 人日 |

**先做 1+2+3**（0.7 人日，一次编译），因为它们直接决定"patch 是否真的生效"。
