# 审计：`getPackageName()` 返回宿主的完整代码链条（2026-12-05，停止试探式修改）

- 触发：用户要求"深入检查代码，不要继续改一点查一点"
- 方法：**把 AOSP 侧与容器侧的完整调用链一次性读完**，找出代码层面唯一可能的分叉点
- 结论：**机制链条完整无缺**，代码上"wrap 成功 ⇒ 必然返回 guest"。
  ⇒ 剩下的唯一解释是**运行时对象身份不一致**，而代码里有一个明确的嫌疑点（`preRegisterActivityToken` 用 `Unsafe` 造的空 record）

## 一、AOSP 侧：`Activity.getPackageName()` 的完整链条

| 层 | 实现 | 是否 override |
| --- | --- | --- |
| `Activity` | 继承 `ContextThemeWrapper` | **无 `getPackageName` override** |
| `ContextThemeWrapper` | 继承 `ContextWrapper`；只 override `getAssets/getResources/setTheme/getTheme/getSystemService/attachBaseContext` | **无 `getPackageName` override**（已核对 AOSP 源码全文） |
| `ContextWrapper` | `Context mBase;`（**package-private**）+ `public String getPackageName() { return mBase.getPackageName(); }` | — |
| `ContextImpl` | `getPackageName()` → `mPackageInfo.getPackageName()` → `LoadedApk.mPackageName`（= **宿主**，被容器 patch） | — |

**⇒ `Activity.getPackageName()` 的唯一决定项就是 `ContextWrapper.mBase`。**

### 1.1 `ContextWrapper.attachBaseContext` 的保护

```java
protected void attachBaseContext(Context base) {
    if (mBase != null) throw new IllegalStateException("Base context already set");
    mBase = base;
}
```

**⇒ 我们的 `mBaseField.set(activity, virtualContext)` 是直接写字段，绕过这个检查；
而后续任何 `attachBaseContext` 调用都会抛异常，不会静默重置 `mBase`。**

**⇒ 代码上：wrap 成功之后，`mBase` 不会被框架改回去。**

## 二、容器侧：wrap 的执行链

```
ActivityThread.performLaunchActivity
  ├─ ContextImpl appContext = createBaseContextForActivity(...)   ← base 是宿主 LoadedApk
  ├─ activity.attach(appContext, ...)                              ← mBase = 宿主 ContextImpl
  └─ mInstrumentation.callActivityOnCreate(activity, r.state)
       └─ NextVmInstrumentation.callActivityOnCreate(activity, icicle)
            ├─ hook.onActivityPreCreate(activity)                  ← 我们的注入点
            │    ├─ 解析 instanceId/apkPath/packageName（成功，无 SKIP 日志）
            │    └─ engine.wrapActivityContext(activity, instanceId, packageName)
            │         ├─ currentBase = activity.mBase（ContextImpl）
            │         ├─ new VirtualContext(base=ContextImpl, guestPackageName=com.sandbox.probe)
            │         └─ mBaseField.set(activity, virtualContext)   ← 写成功（breadcrumb OK）
            └─ super.callActivityOnCreate(activity, icicle)         ← 真正的 Activity.onCreate
                 └─ ProbeActivity.onCreate
                      └─ new Thread(() -> new ProbeRunner(this).run())   ← 子线程
                           └─ Report.env(ctx)  →  ctx.getPackageName()
```

**实测三项证据**：

| 证据 | 值 | 含义 |
| --- | --- | --- |
| `preCreate enter` | 出现 | `onActivityPreCreate` 被调用 |
| `preCreate SKIP` | **未出现** | 三个值都解析成功 |
| `wrapActivityContext OK ... pkg=com.sandbox.probe base=android.app.ContextImpl` | 出现 | **wrap 成功，且参数正确** |
| `env.packageName` | `com.nextvm.app` | **与上面矛盾** |

**⇒ 每一环单独都正确，合起来结果相反。**

## 三、代码里唯一的分叉嫌疑点：`preRegisterActivityToken`

`ActivityThreadHook.preRegisterActivityToken`（L1148-1197）：

```kotlin
// 为满足 TransactionExecutor 的 getActivityClient(token) 查找，预注册一个 record
val record = unsafe.allocateInstance(acrClass)        // ← Unsafe 分配，所有字段为 null/0
setFieldSafe(record, "token", token)
setFieldSafe(record, "intent", intent)
setFieldSafe(record, "activityInfo", info)
// packageInfo 用**宿主的** LoadedApk
setFieldSafe(record, "packageInfo", hostLoadedApk)
mActivities[token] = record
```

**关键**：这个 record 的 **`activity` 字段是 null**（Unsafe 分配后没设）。

**两条可能的时序**：

| 路径 | 会发生什么 |
| --- | --- |
| **① 正常**：`TransactionExecutor` 拿到这个 record → `performLaunchActivity` 创建 **1 个** Activity 并写回 `record.activity` | wrap 与 onCreate 是同一个实例 ✓ |
| **② 异常**：`mActivities` 里**已有**同一个 token 的旧 record（`L1162` 有 `containsKey` 检查，但**只在这个函数里**），或 `ActivityThread` 走了另一条创建路径 | **可能出现两个 Activity 实例**：一个被 wrap、另一个执行 `onCreate` |

**代码依据**：`L1162 if (mActivities.containsKey(token)) return@runSafe` —— 只在"已注册"时跳过，
但**没有机制保证"预注册的 record 就是最终被 performLaunchActivity 填充的那个"**。

## 四、代码审计的确定性结论

| # | 结论 | 依据 |
| --- | --- | --- |
| 1 | `Activity.getPackageName()` 无任何 override，唯一决定项是 `mBase` | AOSP `ContextThemeWrapper` / `ContextWrapper` 全文 |
| 2 | `mBase` 是 package-private 字段，反射可写；`attachBaseContext` 不会静默重置 | AOSP `ContextWrapper` |
| 3 | wrap 的四个环节（解析/preCreate/构造/set）实测全部成功 | v202 breadcrumb |
| 4 | **所以"wrap 成功却返回宿主"在代码上唯一可能是：`Report.env` 的 `ctx` 不是被 wrap 的那个实例** | 反证 |
| 5 | 代码里**唯一**能产生"两个 Activity 实例"的地方是 `preRegisterActivityToken` 的 Unsafe 空 record | §三 |

## 五、下一步（一次验证，不再试探）

已加的两侧字段（`cb7751c` 容器侧 / `2b78fa8` 探针侧）就是为此设计的：

| 探针 `env` 字段 | 容器 breadcrumb 字段 | 判读 |
| --- | --- | --- |
| `ctxIdentity` | `activityId` | **不同 ⇒ 结论 4/5 成立**（两个实例） |
| `baseContextClass` | — | `VirtualContext` ⇒ mBase 已是 wrapper，问题在实例；`ContextImpl` ⇒ mBase 不是我们设的那个 |
| `ctxClass` | — | 确认是 `ProbeActivity` 还是 stub |

**预期**：`ctxIdentity ≠ activityId`。

**若成立，修复方向**（不是再加日志）：
把 `wrapActivityContext` 的目标从"`callActivityOnCreate` 的参数"改成**"从 `ActivityThread.mActivities` 里按 token 查到的 `record.activity`"** ——
与 `performLaunchActivity` 写回的是同一个对象。

## 六、这一轮的教训（对工作方式）

用户批评"改一点查一点"。本轮的做法应该是标准：

1. **先把 AOSP 侧读全**（`Activity` / `ContextThemeWrapper` / `ContextWrapper`）—— 一次确定"唯一决定项"
2. **再把容器侧读全**（`performLaunchActivity` → `callActivityOnCreate` → `onActivityPreCreate` → `wrapActivityContext`）
3. **然后找"代码上唯一可能的分叉点"**，而不是逐个加日志排除

**前四轮的"排除法"本来可以省掉**：如果一开始就读 `ContextWrapper.getPackageName()` 的实现，
就会知道"wrap 成功 ⇒ 必返回 guest"，从而直接怀疑实例身份，而不是怀疑"参数错了""早退了""抛异常了"。
