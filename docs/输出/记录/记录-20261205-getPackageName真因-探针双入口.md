# 记录：`getPackageName()` 返回宿主的真因 —— 探针双入口 + Application 未 wrap（2026-12-05）

- 触发：v203（`cb7751c`）测试，`env.ctxClass` 首次暴露真相
- 结论：**之前的"容器缺陷"判断是误读报告来源**。真相是两个独立问题：
  1. **探针**：`ProbeProvider` 与 `ProbeActivity` **都跑探针且写同一个 `probe-report.json`**，实测拿到的是 Provider 那份（`ctx` = Application）
  2. **容器**：**`Application` 的 `mBase` 没有 wrap**（只有 `Activity` 被 wrap）→ `application.getPackageName()` 返回宿主

## 一、报告来源判定（决定性）

```json
"env": {
  "ctxClass": "com.sandbox.probe.ProbeApplication",
  "ctxIdentity": 163039186,
  "baseContextClass": "android.app.ContextImpl",
  "baseContextIdentity": 82974061,
  "packageName": "com.nextvm.app",
  "identityReady": false
}
```

**`ctxClass = ProbeApplication`** ⇒ 这份报告是 `ProbeProvider` 那条路径写的。

同一轮的 breadcrumb 证明 Activity 侧是好的：

```
[+89ms] preCreate enter com.sandbox.probe.ProbeActivity
[+96ms] wrapActivityContext OK ... pkg=com.sandbox.probe base=android.app.ContextImpl
        activityId=235410774 vctxId=108362199
```

## 二、探针的两个入口（这是探针设计缺陷）

| 入口 | 代码 | `ctx` | 报告写入 |
| --- | --- | --- | --- |
| **`ProbeProvider.onCreate`** | `new ProbeRunner(ctx).run()` + `Report.flush(ctx, payload)` | `getContext()` = **Application** | `probe-report.json` |
| **`ProbeActivity.onCreate`** | `new ProbeRunner(this).run()` + `Report.flush(this, payload)` | `this` = **Activity** | **同一个文件** |

**`Report.flush` 固定写 `probe-report.json`**（`Report.java:156`），后完成者覆盖先完成者。

**⇒ 报告内容取决于"哪条线程先跑完"，不确定。**

这解释了为什么：
- `env.packageName` 一直是宿主
- 但 breadcrumb 一直显示 `wrapActivityContext OK`

**两者根本不矛盾 —— 它们来自不同的对象。**

## 三、两个真实问题（分开处理）

### 3.1 探针：双入口写同一文件（**必须修**）

| 修法 | 说明 |
| --- | --- |
| **A（推荐）** | 两个入口写**不同文件**：`probe-report-provider.json` / `probe-report-activity.json`；`env` 里加 `entry=provider\|activity` |
| B | 只保留 Provider 入口（删 Activity 的探针启动）—— 但会失去"Activity 视角"的测试 |
| C | `payload` 里加 `stage` 字段（`Report.flush(ctx, payload, stage)`）—— 仍会互相覆盖 |

**A 最干净**：两份报告并存，能对比 Application 视角 vs Activity 视角。

### 3.2 容器：`Application` 的 `mBase` 没有 wrap（**能力缺口**）

| 事实 | 依据 |
| --- | --- |
| `Application` 的 `mBase` = 宿主 `ContextImpl` | `env.baseContextClass = android.app.ContextImpl`（`ctx` = Application） |
| 容器只对 `Activity` 做了 wrap | `VirtualEngine.wrapActivityContext` 只接受 `Activity` |
| `VirtualServiceLifecycleManager` 对 **Service** 做过同类 wrap | L239-241 `mBase?.set(service, virtualContext)` |

**⇒ 三类组件里，只有 Application 没有 wrap。**

**影响**：任何通过 `getApplicationContext()` / `Application.getBaseContext()` 读包名的代码会拿到宿主
（SDK 常见写法：`context.getApplicationContext().getPackageName()`）。

**修法**：在 `ActivityThreadApplicationPatch`（或 `ensureGuestApplicationBooted` 之后）加一次：

```kotlin
val guestApp = getGuestApplication(instanceId)
val mBaseField = ContextWrapper::class.java.getDeclaredField("mBase")
mBaseField.isAccessible = true
val cur = mBaseField.get(guestApp) as? Context
if (cur !is VirtualContext) {
    mBaseField.set(guestApp, VirtualContext(base = cur, instanceId, packageName, sandboxManager))
}
```

**风险**：`Application` 的 context 被换会影响 `registerComponentCallbacks` / `getResources` 等，
需要真机验证（via 是否仍正常）。

## 四、我需要承认的判断错误

| 轮次 | 我说过 | 实际 |
| --- | --- | --- |
| 2026-12-05 上午 | "这是容器缺陷：`getPackageName()` 未替换" | ❌ Activity 侧已替换；只有 Application 没替换 |
| 之后 | "`preCreate` 早退跳过 wrap" | ❌ 早退未触发 |
| 之后 | "`wrapActivityContext` 抛异常被吞" | ❌ 成功执行 |
| 之后 | "传进去的 `packageName` 是宿主" | ❌ 参数正确 |
| 之后 | "`Report.env` 的 ctx 不是被 wrap 的 Activity 实例" | ✅ **方向对了，但原因不是"两个 Activity 实例"，而是"ctx 是 Application"** |

**根因是最后一次才找到的，前面四轮都在同一条错误假设下打转**（都假设 `env` 来自 Activity）。

**如果第一次测试就读 `env.ctxClass`/`timeline`，可以直接定位** —— 这也是为什么"先读全代码/先看全数据"比"逐个加日志"高效。

## 五、下一步（两个修复，分开做）

| 序 | 事项 | 归属 | 规模 |
| --- | --- | --- | --- |
| **1** | 探针双入口写不同文件 + `env.entry` 字段 | 探针 | ~20 行 |
| **2** | 容器给 `Application.mBase` 加 wrap | 容器 | ~15 行 |

**1 必须先做**：否则后续任何测试都无法区分"Application 视角"与"Activity 视角"。

**2 要做但要验证**：`Application` context 被换的影响面比 Activity 大（`getResources`/`registerComponentCallbacks`）。

## 六、取证

- `probe-reports/c-cb7751c/probe-report.json`（`ctxClass=ProbeApplication`）
- 同轮 breadcrumb：`wrapActivityContext OK ... pkg=com.sandbox.probe`
- 容器：`container-baseline-v150-cb7751c.apk`（v203）；探针：`probe-main-2b78fa8`
