# 调研：重构基线怎么选 —— 回退到"最后不崩的版本"还是以 A 为基线（2026-11-30）

- 时效：2026-11-30。触发复核：任何"回退重来"的提议 / native 主干改动
- 可信度：**A**（git 提交图 + `--shortstat` + 行数统计）；"该不该回退"的判断是 **B**（依据规则 7/10/18.2 + 本页数据）
- 相关：`docs/输出/记录/记录-20261130-A-B双路线真机对照.md`、`docs/输出/调研/调研-重复定义与代码膨胀-20261130.md`

## 一、"最后不崩"的版本是哪一个（git 图定论）

容器仓库提交信息里能直接读出崩溃的引入点：

| 提交 | 时间 | 内容 | 探针 |
| --- | --- | --- | --- |
| `04df55c` | 11-29 16:28 | 统一诊断（libcTrace 三字段 / `rules=`） | ✅ **能跑完** |
| `a9885dd` | 11-29 21:02 | **新增加载监视**：`libart.android_dlopen_ext` + `libdl.__loader_android_dlopen_ext` 各放行 1 符号 | ❌ 开始崩 |
| `144cdcd`→`487dc6b` | 11-29 22:26–22:52 | 连修 4 个使加载监视失效的 bug（`classify_lib` 短路 / `rela_dyn` 判空 / 硬编码跳过 libart / hook 表缺符号） | 崩 |
| `9a04fd2` | 11-29 22:50 | `.rela.dyn` 只处理 `GLOB_DAT`，提交信息原文：**"实测 SIGSEGV 崩在 probe-runner 线程"** | 崩 |
| `32088b3` | 11-30 16:35 | 加载监视异步化 B′ | 崩（本轮验证） |
| `29b40c6`（exp/patchA） | 11-30 | `d_ptr` 归一化 | ✅ round 跑完、`applied` 2→3 |

⇒ **"最后不崩"的代码点 = `04df55c`（= `a9885dd^`，加载监视引入点的父提交）**。
崩溃不是"代码变乱"，而是**加载监视改变了 patch 时机**（新加载的库在 patch 时可能还没完成 `dynamic` 重定位）。

## 二、回退的代价：老版本到现在只差 **670 行**

```
git diff --shortstat 04df55c 32088b3
 9 files changed, 670 insertions(+), 31 deletions(-)      # 13 个提交
```

| 目录 | + | − | 文件 |
| --- | --- | --- | --- |
| `core/hook/src/main/cpp`（native-hook.cpp） | 270 | 21 | 1 |
| `core/hook/src/test/cpp`（lib_filter_test） | 186 | 0 | 1 |
| `core/hook/src/main/cpp/core`（lib_filter / diag_path） | 100 | 0 | 2 |
| `core/virtualization/.../lifecycle/startup` | 58 | 9 | 1 |
| `core/hook/src/main/java/.../hook` | 36 | 1 | 2 |
| 其余（engine / app） | 20 | 0 | 2 |

也就是说：**回退到 `04df55c` 只能拿回 670 行以内的东西，其中崩溃修复只需 ~50 行**。

## 三、回退**解决不了**的项目（老版本同样存在）

| 问题 | `04df55c`（老） | `32088b3`（现） | 回退能改善？ |
| --- | --- | --- | --- |
| `native-hook.cpp` 体量 | **7,826 行** | 8,619 行 | ❌ 仍然是巨型文件 |
| 代码文件数 / 代码总行数 | 216 / 58,735 | 216 / 更高 | ❌ 一样 |
| 9 组同名常量跨文件定义（`BIND_TIMEOUT_MS` 8000/5000 等） | 已存在 | 已存在 | ❌ |
| `splitTabs` ×4、trace 双实现 | 已存在 | 已存在 | ❌ |
| 加载监视（M1/M2）能力 | **没有** | 有（且已能 `applied=2`） | ❌ 回退等于**放弃该能力** |

## 四、结论：不提议回退，提议"以 A 为基线，分阶段清理"

> **2026-11-30 傍晚补证（真机矩阵，见 `记录-20261130-组合矩阵与稳定基线对照.md`）**
>
> | 版本 | `suite=all`（含 native） |
> | --- | --- |
> | `84b56ba`（**加载监视引入前**，被视为"最后稳定版"） | ❌ 崩：`fault 0x9da0` × 5，`probe-runner-pr` |
> | `32088b3` | ❌ 崩：`patch_thread_main` → `patch_library_got`，`0x9da0` |
> | B `8b1fb80` | ❌ 崩：`patch_lib_by_name` → `patch_library_got`，`0x9da0` |
> | **A `29b40c6`** | ✅ **105 项 / ok=100 / fail=1（P28，判读为合规）** |
>
> ⇒ **"老版本 = 安全可靠环境"只在 `round`（J/F/D）类能力上成立**；
> 一旦要求 native 覆盖（`X/N/H`），老版本同样崩。**A 才是当前唯一"全能力可用"的稳定基线。**
> 所以"从老版本开始重构"不成立：它既不更干净（`native-hook.cpp` 当时已 7,826 行），也不更安全。

**理由（按重要性）**

1. **回退几乎无收益**：相差 670 行，且这些行是"能力"（加载监视 / 诊断 / 层级档位），不是垃圾。
2. **崩溃已经修好，且修法可测**：A 的改动是 `patch_library_got` 里 4 处指针归一化 + 窗口校验（纯逻辑，host 可测），
   比"回退 + 重做 13 个提交"便宜一个数量级。
3. **膨胀的根因不在最近这 670 行**：`native-hook.cpp` 在 `04df55c` 时已 7,826 行。
   换句话说，**重构需求与崩溃完全无关**，拿崩溃当"回退理由"会掩盖真正的架构债。
4. **A 已经证明了方向**：`applied` 2→3、`slots` 17→29、探针自己的 `libprobe.so` 首次打上 12 个符号，
   `round` 下探针 `fail=0`。回退会把这些收益一起丢掉。

**建议的执行顺序**

| 阶段 | 做什么 | 判据 |
| --- | --- | --- |
| S0 | 把 A 合入 `baseline-v150`（补镜像文档 + host 测试） | `cpp-core-test` 通过；真机 `round` 零 fail |
| S1 | 清理型重构（零行为变化）：`BIND_TIMEOUT_MS` 改名、GMS 包名/`STUB_PREFIX`/`MAX_PROCESS_SLOTS` 收敛、`splitTabs` 抽 `test_util.h` | 编译 + 单测；`git diff` 里无逻辑分支变化 |
| S2 | `native-hook.cpp` 按职责拆（路径 hook / 诊断反检测 / JNI 桥 / 加载监视） | 规则 7/9/10 全套 + 真机 5 项 |
| S3 | 再谈"只 patch 刚加载的库"（B 的性能收益），以及 binder `Parcel::writeInt` 崩溃 | 见 A/B 对照记录 §五 |

## 五、待确认 / 可能错

1. `84b56ba`（11-29 14:55 的 release asset）不在本地克隆里，**没有逐个验证各 release 产物**；
   本文用"提交图 + 提交信息"定位引入点，再用 `04df55c` 的实机验证补证（见 §六）。
2. `04df55c` 的"不崩"证据来自当时的记录（`entries=98 fail=2(J26,J27)`、`100 项 fail=2`），
   本轮会重编该版本再跑一次 `all`，把证据补齐。
3. "老版本没有 binder `Parcel` 崩溃"这一点未知 —— 该崩溃可能与 native 无关（`round` 下不出现），
   若 `04df55c` 跑 `all` 也崩在 Parcel，则说明它**不是新引入的**，而是 `all` 模式长期未被覆盖。

## 六、补证（本轮正在做）

- [ ] 编 `04df55c` → 装 → `suite=all` → 记录探针是否跑完、`N03–N09` 结果、是否崩 Parcel
- [ ] 装 A（`29b40c6`）→ **卸载 via**（X1/X2 走前置守卫 SKIPPED）→ `suite=all` → 拿 `N03–N09`
- [ ] A 的开关组合矩阵（`loadMonitor` 0/1 × `javaIo` 0/1 × `suite` round/all）
