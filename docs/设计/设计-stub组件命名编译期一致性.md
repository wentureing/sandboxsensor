# 设计：stub 组件命名 —— 让编译器保证「类 / manifest / 名字表」三者一致

- 日期：2026-12-10
- 状态：**设计稿（未实施）**
- 关联：`docs/架构/架构-总览.md` §7.4、`docs/计划/README.md` §1.11.3、`记录-20261203` §17.8（L11）
- 触发：gitdiagram 图上出现 `VirtualEngine → StubComponents` 的"逆向边"，核对后发现是误报，但暴露了真实的脆弱点

---

## 一、问题：同一份命名知识写在三个地方，靠字符串对齐

| # | 位置 | 形态 | 谁维护 |
| --- | --- | --- | --- |
| 1 | `app/.../stub/StubComponents.kt` | `object P0 { class Standard00 : StubActivity() }`（10 槽 × 20 类 = 200 个） | 手写 |
| 2 | `app/src/main/AndroidManifest.xml` | `<activity android:name=".stub.P0$Standard00" android:process=":p0" android:taskAffinity="com.nextvm.vt.p0.s00"/>` | 手写 |
| 3 | `core/virtualization/.../StubRegistry.kt` | `"$STUB_BASE.P$slot\$Standard%02d".format(i)` | 字符串拼 |

**后果**：

| 改动 | 谁会漏 |
| --- | --- |
| 加一个槽位 | manifest 手写 20 条 + `MAX_PROCESS_SLOTS` 常量 |
| 改前缀 / 嵌套类名 | 第三处（字符串）与第一、二处同时失配，**编译器一个字都不报** |
| 删一个 stub | manifest 仍声明它 ⇒ 启动落到未使用的组件（或反之） |
| 改名（如 `Standard00` → `Std00`） | 三处全改，否则 `parseSlotFromStubClass` 的正则失效 |

**已有事故**：L11（`Standard00` 与 guest 内部硬编码 stub 名重叠）；`§17.11` 的 `onGuestStarted` 漏挂也是同一类"两处必须同时改、无编译期约束"的问题。

**目标**：把"三方一致"从**人工纪律**变成**构建失败**。

---

## 二、方案对比

| 方案 | 做法 | 编译期保证 | 改动量 | 风险 |
| --- | --- | --- | --- | --- |
| A. 接口注入（app 手写名字表） | `core:model` 定 `StubCatalog` 接口，app 用 `P0.Standard00::class.java.name` 实现 | 只保证"类存在"；**manifest 仍手写** | 小 | 低（但没解决 manifest） |
| B. Gradle task 解析源码生成 manifest | task 读 `StubComponents.kt` 文本，生成 manifest 片段 | 强（manifest 与代码同源） | 中 | 中（文本解析脆弱） |
| **C. KSP 注解 → 生成 catalog + 校验 manifest** | 注解 `@StubSlot`，KSP 生成名字表；构建期比对 manifest | **强** | 中（**项目已有 KSP**） | 中（首个自定义 processor） |
| D. 把 `StubComponents` 移进 `core:virtualization` | 类与生成逻辑同模块，直接 `::class` | 强 | 大 | **高**：包名/进程/affinity 全变，破坏 L11 与线上数据 |

**⇒ 推荐 C**。理由：项目**已经全模块启用 KSP**（`libs.versions.toml` 的 `ksp = "2.0.21-1.0.28"`，各模块 `ksp(libs.hilt.compiler)`），
再加一个自有 `SymbolProcessor` 不引入新构建链；D 会让 200 个组件的 `android:name` 全变，不可接受。

---

## 三、方案 C 的设计

### 3.1 单一真相：注解标在"槽对象"上（不是 200 个类各标一次）

```kotlin
// app/src/main/java/com/nextvm/app/stub/StubComponents.kt
@StubSlot(slot = 0, process = ":p0", affinityPrefix = "com.nextvm.vt.p0")
object P0 {
    class Standard00 : StubActivity()
    class Standard01 : StubActivity()
    // … 共 20 个
}
```

KSP 处理 `@StubSlot`：

| 输入 | 输出 |
| --- | --- |
| `P0` 的所有嵌套类 | 按类名解析 `kind` + `index`：`Standard00`→(STANDARD,0)、`SingleTop00`→(SINGLE_TOP,0)、`S00`→(SERVICE,0)、`CP00`→(PROVIDER,0)、`R00`→(RECEIVER,0) |
| `slot` / `process` / `affinityPrefix` | 写进 catalog 与校验清单 |

**为什么不给 200 个类逐个加注解**：重复且容易漏；标在 `object` 上只需 10 处。

### 3.2 KSP 生成三样东西

```kotlin
// 生成 1：app/build/generated/ksp/.../StubCatalogImpl.kt
object StubCatalogImpl : StubCatalog {
    override val slots: List<StubSlotSpec> = listOf(
        StubSlotSpec(0, ":p0", "com.nextvm.vt.p0",
            standard = listOf(P0.Standard00::class.java.name, …),
            singleTop = listOf(P0.SingleTop00::class.java.name, …),
            service = listOf(P0.S00::class.java.name, …),
            provider = listOf(P0.CP00::class.java.name, …),
            receiver = listOf(P0.R00::class.java.name, …)),
        …
    )
}
```

```kotlin
// 生成 2：app/build/generated/ksp/.../StubManifestExpectation.txt
// 每行：slot\tprocess\taffinity\tcomponent 全名
0	:p0	com.nextvm.vt.p0.s00	com.nextvm.app.stub.P0$Standard00
…
```

```kotlin
// 生成 3：reverse 索引（供 parseSlotFromStubClass 用，替代正则）
object StubReverseIndex {
    private val byName: Map<String, Int> = mapOf("com.nextvm.app.stub.P0\$Standard00" to 0, …)
    fun slotOf(component: String): Int? = byName[component]
}
```

### 3.3 编译期保证链（三条断言，全部"红在构建"）

| # | 断言 | 由谁保证 | 失败表现 |
| --- | --- | --- | --- |
| 1 | **类存在**：catalog 里每个名字都来自 `X::class.java.name` | Kotlin 编译器 | `Unresolved reference` |
| 2 | **manifest 与 catalog 一致**：`preBuild` 任务解析 `AndroidManifest.xml` 的 stub 组件集合，与 `StubManifestExpectation.txt` 逐条比对 | Gradle task（新增，~40 行） | 构建失败 + 打印"manifest 有/缺哪条" |
| 3 | **消费方不拼字符串**：`StubRegistry` 只从 `StubCatalog` 取名，`SlotReconciler` 用反向索引 | `check-imports` 风格的自写 lint（可选） | 静态检查红 |

**关键点**：断言 2 是"校验"而不是"生成"，所以**不需要改现有 manifest 的写法**（200 条继续手写），风险最低；
等它稳定运行一段时间后，再把 manifest 改成"由 catalog 生成"，彻底消除手写（见 §3.5 第 3 步）。

### 3.4 迁移步骤（每步可独立提交、可回退）

| 步 | 内容 | 判据 |
| --- | --- | --- |
| **1** | `core:model` 加 `StubCatalog` / `StubSlotSpec` **接口与数据结构**（零实现） | `module-test` 绿；无行为变化 |
| **2** | 写 `StubSlot` 注解 + KSP processor（放在新模块 `tools/ksp-stub`，或 app 的 `ksp` 配置） | 单独跑 `:app:kspDebugKotlin` 生成三份文件，人工比对与现有 manifest 一致 |
| **3** | `StubRegistry` 改为从 `StubCatalog` 注入取名（`stubAllocator` 已有依赖注入通道） | `TASKS`/`LAUNCH` 行为不变；golden 12/12 |
| **4** | `SlotReconciler.parseSlotFromStubClass` 改用反向索引 | 单测 S1–S10 绿 |
| **5** | 加 manifest 校验 Gradle task（断言 2），挂在 `preBuild` | 故意删一条 manifest → 构建失败（负例验证） |
| **6**（可选） | manifest 改为由 catalog 生成 | 200 条手写删除 |

### 3.5 与本项目规则的相容性

| 规则 | 怎么满足 |
| --- | --- |
| 规则 9（三件套） | KSP processor 需要自己的单测（纯 JVM，用 Kotlin compile-testing 或直接导出文本比对）；`StubCatalog` 有 `StubCatalogTest` |
| 规则 21（native 契约冻结） | 本方案不碰 JNI / `.so` / `NS_*` |
| 规则 7（镜像文档） | 新增 `StubCatalog` / `StubCatalogImpl` / processor 各配镜像文档 |
| 用户口径（不轻易为测试改探针） | 不涉及探针 |

---

## 四、明确不做

| 项 | 理由 |
| --- | --- |
| 方案 D（把 `StubComponents` 移进 core） | 200 个组件全名变化，manifest/进程/affinity 全动，且 L11 已证明这类改动容易出事 |
| 把 `MAX_PROCESS_SLOTS` / `STUB_ACTIVITIES_STANDARD` 改成编译期生成 | 常量本身没问题，问题在"名字三方对齐" |
| 为"让图好看"去消除 `invokeOriginal` 重复 | 见 `计划/README` §1.11.3：那是上游模板，属 S-1 的工作 |

---

## 五、一句话

**注解标在 10 个槽对象上 → KSP 用 `::class.java.name` 生成名字表 → Gradle 校验 manifest 与名字表一致**；
三条链全在构建期，改名字/改数量/删组件**都会让构建失败**，而不是等真机 `LAUNCH` 时才炸。
