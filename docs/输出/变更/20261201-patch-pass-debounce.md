# 变更：patch pass 去抖（debounce）+ 可观测（2026-12-01）

- 触发：用户问「能否降低 `late_passes=44`」；要求先依据源码判断是否过量
- 结论：**确认过量**，本批做去抖 + 计数器 + 探针项

## 一、判断依据（源码 + 实测）

| 事实 | 证据 |
| --- | --- |
| 每次 pass **全量遍历** | `patch_newly_loaded_libraries()` → `dl_iterate_phdr(install_hooks_callback)`（`native-hook.cpp:2607`） |
| 单次遍历规模 | `libs=19,207`（+5s/+20s 都这个量级） |
| 实际新增库 | `late_libs=3` |
| pass 次数 | `late_passes=44` |
| ⇒ 空跑率 | **(44−3)/44 = 93%** |
| 触发点密度 | `request_patch_pass()` 挂在 `hooked_dlopen` / `hooked_android_dlopen_ext` / `hooked_loader_android_dlopen_ext` 三处（`:1171/:1219/:1261`），app 启动会连续 dlopen 数百个库 → **数百次请求** |
| 无去抖 | `wait_for(200ms)` 只是兜底，`notify_one` 立即唤醒 → 请求基本一对一映射成 pass |

**结论**：每次 `dlopen` 都触发一趟 1.9 万库的全量遍历，而绝大多数趟什么也没打上 —— 过量。

> 注：`install_hooks_callback` **已有**早退（`g_patched_bases` 去重、linker/vdso/self、`is_hardcoded_skip_lib` 都在解析 `PT_DYNAMIC` 之前），
> 所以单趟成本主要来自「1.9 万次回调 × 每回调约 8–10 次 `strstr` + 1 次 set 查找」，不是 ELF 解析。

## 二、改动

| # | 文件 | 内容 |
| --- | --- | --- |
| 1 | `native-hook.cpp` | ① `request_patch_pass()` 用 `exchange` 判重：已有未处理请求时只累加 `patch_merged`，不再重复 notify<br>② `patch_thread_main()` 加 **50ms 去抖**：唤醒后再等一小段吸收突发请求，开跑前清 dirty（pass 遍历的是实时库集合，不会漏）<br>③ `NativeHookStats` 增 `patch_merged`，`hook stats` 末尾增 `patch_merged=` |
| 2 | `probe/.../ProbeRunner.java` | 新增 **`H8.patch_passes`**：读 `hook stats` 的 `late_passes=` / `late_libs=` / `libs=` / `patch_merged=`，输出"空跑率"，并在 **`late_passes > 8`** 时 fail |
| 3 | `docs/输出/探针-检测项清单.md` | 登记 H8（107 项） |

## 三、判据

| 层 | 判据 |
| --- | --- |
| 容器 | `hook stats` 出现 `patch_merged=`（>0 证明去抖生效）；`late_passes` 明显下降 |
| 探针 | `H8.patch_passes = ok`（`late_passes ≤ 8`）；报告项数 106→**107** |
| 真机 | 其余 105 项不回归：`applied=3 slots=29`、`applied=12`、`unrelocated=0`、零崩溃 |
| 反证 | 若 `late_passes` 仍 >8 但 `patch_merged` 大，说明请求仍在 pass 执行期间到达 → 需要下一批（pending 队列/B 方案） |

## 四、风险与回退

| 风险 | 说明 |
| --- | --- |
| 去抖延迟 patch 生效 50ms | 可接受：pass 本身就要几百 ms；探针等 10s |
| 去抖期间的新库被"漏掉" | 不会：pass 遍历的是**实时库集合**（`dl_iterate_phdr`），且开跑前清 dirty 后若仍有请求会再触发一趟 |
| `patch_merged` 计数语义 | 只统计"到达时已有未处理请求"的次数，不代表丢请求 |
| 回退 | `git revert`；`kPatchDebounceMs` 置 0 即恢复旧行为 |

## 五、验证步骤

1. `container-build` → 装包（`install -r`，等 10s）
2. 跑 `suite=all` → 看 `H8` 与其余 105 项
3. `run-as grep 'hook stats' files/debug-trace.log | tail -2` → 对比 `late_passes` / `late_libs` / `libs` / `patch_merged`
4. 与 `probe-reports/d05dea1-via`（`late_passes=44 late_libs=3 libs=19207`）对照
