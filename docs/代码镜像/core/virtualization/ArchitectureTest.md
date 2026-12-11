# ArchitectureTest（包级依赖断言）

> 路径：`core/virtualization/src/test/java/com/nextvm/core/virtualization/ArchitectureTest.kt`
> 核实基准：容器 `baseline-v150` @ M3-3 后 / 2026-12-11
> 关联：`AGENTS.md` 规则 24、`tools/metrics/module-deps.mjs`

## 职责

把"包级依赖方向"从人工 review 变成 **CI 红**。用 [Konsist](https://docs.konsist.lemonappdev.com/) 扫描本模块源码，
断言三条不变量：

| 用例 | 断言 | 为什么 |
| --- | --- | --- |
| `A1` | `process` 包**不得** import `engine` 包 | `process/` 是被拆出来的目标包，反向依赖会让它变成 engine 的附庸 |
| `A2` | `diag` 包**不得** import `engine` 包 | 诊断必须独立于被测实现（规则 14：探针只读观测） |
| `A3` | `engine` 包**不得** import `ui` 包 | 门面不应反向依赖 UI |

**不负责**：模块级依赖（`core:a → core:b`，由 `module-deps.mjs` 查）、命名/格式（规则 8 的 KDoc 最小化不在本测试范围）。

## 函数

| 函数 | 作用 |
| --- | --- |
| `scope` | `Konsist.scopeFromModule("core/virtualization")`，只扫本模块（不依赖项目根路径） |
| `offenders(fromPkg, toPkg)` | 返回"fromPkg 里 import 了 toPkg"的 `文件 -> import` 列表；空 = 通过 |

## 偏差登记

| 偏差 | 内容 | 判定 |
| --- | --- | --- |
| 只断言"不存在"，不建白名单 | 现在三条都成立，不需要豁免 | 必要（先严后宽） |
| 只扫 `core/virtualization` | 其他模块的包级约束尚未加 | 临时（按需追加，不一次性全铺） |

## 约束与坑

1. **Konsist 版本**：`0.17.3`（`libs.versions.toml`），Kotlin 2.0.21 兼容；依赖走 Gradle 缓存（`Cache Gradle home` 已覆盖）。
2. **`KoFile.packagee`** 有两个 `e`（`package` 是 Kotlin 关键字）。
3. **失败信息要带 offenders 列表**：只说"不通过"没法定位，所以 `assertTrue` 里拼了具体文件与 import。
4. **首次接入可能红**：若某条断言在现有代码里已不成立，说明**发现了真实问题**（不是测试错），按规则 18.4 判定后修代码或登记偏差。
5. **本地不跑**：Konsist 依赖走 Gradle，按「测试全部在 CI」口径只在 `module-test` 执行。
