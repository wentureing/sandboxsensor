# TelephonyManagerProxyHandler.kt

## 职责

- 负责：`ITelephony` 代理的**虚拟 / 非虚拟分派**。虚拟调用时：设备标识类方法走 `DeviceIdentifierPolicy`（抛 `SecurityException` 或返回配置值）；SIM 状态 / 机型 / 运营商 / 网络类型返回固定值或转发；非虚拟调用一律转发原实现。
- 不负责：代理安装（`SystemServiceProxyManager.installTelephonyProxy`，`silent` 字段 `sITelephony` 或 `ServiceManager` 缓存）；身份数据派生（`DeviceIdentity` / `DeviceIdentityDeriver`）；异常文案与 SDK 门限（`DeviceIdentifierPolicy`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `invoke(proxy, method, args): Any?` | `InvocationHandler` 入口：虚拟调用前后 `svcTrace("telephony", …)`；虚拟判定 `manager.isVirtualCallOrArgs(pid, args)` | `pid = safeMyPid()`（-1 表示取不到） |
| `invokeDispatch(proxy, method, args, isVirtual): Any?` | 虚拟 + `DeviceIdentifierApi.fromMethodName` 命中 → `DeviceIdentifierPolicy.decide(api, Build.VERSION.SDK_INT, MODE_NULL, uid)`：`Throws` 抛 `SecurityException`，`Value` 返回，`PassThrough` 继续；然后按方法名分派 | **`SecurityException` 原样重抛**（直接抛出 **以及 `Method.invoke` 包装的 `InvocationTargetException.cause`**，2026-12-16）；其它异常 → `getDefaultForMethod` |
| `handleGetDeviceId` / `handleGetImei` / `handleGetSubscriberId` / `handleGetLineNumber` / `handleGetSimOperator` / `handleGetNetworkOperator` / `handleGetSimSerial` / `handleGetSimState` / `handleGetMeid` / `handleGetNetworkType` | 各方法的虚拟返回：有 `deviceProfiles[pid 的 instance]` 用 profile，无则 `invokeOriginalOf`；`getSimState*` 固定 `5`，`getPhoneType` 固定 `1`，`getNetworkType*` 直接转发 | 非虚拟 → `invokeOriginalOf`；**`getLine1Number*` 先按 guest 视图判 `READ_PHONE_STATE/READ_SMS/READ_PHONE_NUMBERS`（`manager.guestPermissionGrantedAny`），拒绝 → 抛 `SecurityException("getLine1NumberForDisplay: Neither user <uid> nor current process has …")`** |
| `getDefaultForMethod(methodName): Any?` | 异常兜底：`*NetworkType*` → 13（LTE）、`*SimState*` → 5、`*PhoneType*` → 1、其它 → null | — |
| `generateFakeImei` / `generateConsistentDigits` / `luhnCheckDigit` | 确定性伪 IMEI / 摘位数字 / Luhn 校验位 | 纯函数 |
| `safeMyPid()` / `safeMyUid()` | `android.os.Process.myPid()/myUid()` 的 `runCatching` 包装（失败 -1） | 单测用 android stub 不抛 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 2026-12-16 从 `SystemServiceProxyManager.kt`（1518-1706 行）迁出，包改为 `com.nextvm.core.binder.proxy.identity` | 拆分（计划 §三.1 #3）：handler 与门面/安装分离 | 等价搬迁（`check-refactor-equivalence` 对照原实现） | `git show 433eae7:<旧路径>` |
| `invokeOriginalOf` 由 `private` 改 `internal` | 跨包（`proxy` → `proxy.identity`）调用同一顶层实现（不复制第 2 份） | 可见性变更（规则 9） | `node tools/lint/kotlin-lint.mjs --deps SystemServiceProxyManager.kt TelephonyManagerProxyHandler.kt` |
| `android.os.Process.myPid()/myUid()` 改为 `safeMyPid()/safeMyUid()` | 纯 JVM 单测下 android.jar stub 调 `Process.myPid()` 抛 `RuntimeException("Stub!")`，会让 handler 完全不可测；真机行为等价（永不失败） | 结构性改造（允许不等价，语义等价） | 单测 `TelephonyManagerProxyHandlerTest` 7 条 |
| 虚拟标识方法固定传 `DeviceIdentifierPolicy.MODE_NULL`（未读 `GuestProcessIdentity` 的配置） | 沿用原实现；配置化在计划 §三.1 #6（`mode` 单一来源） | 待修（现状） | `DeviceIdentifierPolicy` + Gaia §5.6 |
| 虚拟且 `deviceProfiles` 无该 pid 时 `invokeOriginalOf` 原实现（可能返回宿主真实值） | 沿用原实现；`deviceProfiles` / `registerProcessPid` 目前无生产调用点 | 已知偏差（见计划） | 真机值可被 guest 读到 |
| `getDefaultForMethod` 仅在**非 `SecurityException`** 异常时给默认值；`SecurityException` 自 2026-12-16 起**原样重抛**（直接抛出的 + `InvocationTargetException` 解包后的 cause 两种） | 真机无权限抛 `SecurityException`，吞掉会误导 SDK（见记录-20261216-异常被吞缺陷盘点与deepseek权限重评估 §2）。CI `49762374924` 暴露：`Method.invoke` 包了 `InvocationTargetException`，原先只 catch 直接 `SecurityException` → 重抛未生效（被 `catch (Exception)` 吞成默认值） | 已修（SecurityException，含解包）；非 Security 异常仍默认（中性） | 单测 `security exception propagates to caller`；`TelProxy` warn 日志 |
| `getLine1Number` / `getLine1NumberForDisplay` 在 guest 视图拒绝时抛 `SecurityException: getLine1NumberForDisplay: Neither user <uid> nor current process has android.permission.READ_PHONE_STATE, android.permission.READ_SMS, or android.permission.READ_PHONE_NUMBERS` | 对齐 Gaia 实测（§5.7：Gaia 关电话权限 → 该文案；宿主/容器有权限时为 `""`）；权限判定走 `SystemServiceProxyManager.guestPermissionGrantedAny`（先 noteUsed 再 decide，取不到 guest 时保守 true） | 对齐真机（2026-12-16） | 单测 `virtual getLine1Number without guest context returns empty`；`svcTrace policy=permission=denied` |

## 约束与坑

- **虚拟判定看 `manager.isVirtualCallOrArgs`**：`pidToInstance` 表为空表（`registerProcessPid` 无生产调用者），真机路径实际靠「进程名 == guest 包名」或参数里的虚拟包名；跨进程调用（`callingPid != myPid`）当前恒判非虚拟。
- **纯 JVM 单测**：`Build.VERSION.SDK_INT` 为 `0` ⇒ `DeviceIdentifierPolicy.isLockedApi` 恒 false ⇒ 设备标识方法走 `PassThrough`（不覆盖抛异常/返回值分支；那部分由 `core:model` 的 `DeviceIdentifierPolicyTest` 覆盖）。
- **单测触发虚拟分支的方式**：`registerVirtualApp(pkg, instanceId, slot)` + 参数里放虚拟包名（`isVirtualCallOrArgs` 的字符串兜底）；无参方法用 `registerProcessPid(-1, …)` + `safeMyPid()` 在纯 JVM 返回 `-1`。
- `svcTrace` 只在虚拟调用记录（服务名 `telephony`）；`Timber` 的 `TelProxy` tag 在未 plant tree 时为空操作。
- `kotlin-lint --deps SystemServiceProxyManager.kt TelephonyManagerProxyHandler.kt`（2026-12-16）：31 条全部为**同名私有成员误报**
  （`original` / `manager` 是新类自己的构造属性；`invokeDispatch` 是自身方法；脚本把旧文件里同名 `private` 当成了来源）。
  已人工确认无真实越界。`check-imports` / `check-duplicate-imports` / `kotlin-lint` / `check-test-fn-names` 全部通过。
- 等价性：`generateFakeImei` / `generateConsistentDigits` / `luhnCheckDigit` / `getDefaultForMethod` 逐字等价；
  `invoke` / `invokeDispatch` / `handleGet*` 与旧实现仅差 `android.os.Process.myPid()/myUid()` → `safeMyPid()/safeMyUid()`
  （已登记的允许不等价项，语义等价）。
