# ActivityBinderWrap（代码镜像）

> 路径：`core/binder/src/main/java/com/nextvm/core/binder/proxy/ActivityBinderWrap.kt`
> 核实基准：容器 `exp/webview-translate` @ `63f7231` / 2026-12-15

## 职责

**raw-binder 层的 `startActivity` 拦截器**：在 `IActivityManager` 的 `transact` 入口按 Parcel 布局改写参数。

**它与 `ActivityManagerProxy` 是两条并列入口，不是替代关系**：

| 入口 | 层次 | 何时生效 | 占比 |
| --- | --- | --- | --- |
| **`ActivityManagerProxy`** | 动态代理（`InvocationHandler`） | 绝大多数 `startActivity` | **主路径** |
| **`ActivityBinderWrap`** | raw `IBinder.transact` | 引导期 `/ 系统缓存了 raw binder / 动态代理没覆盖到的调用点 | 兜底 |

**⇒ 两条入口都要调 `onGuestStarted`**。2026-12-10 实测：只挂本类时回调**从未被调用**，三轮才定位（`记录-20261203` §17.11）。

**不负责**：`IActivityManager` 的其它方法（只拦 `startActivity`）。

## 函数

| 签名 | 作用 | 关键前提 |
| --- | --- | --- |
| `install(context)` | 用 `sService` 反射把 raw binder 包一层 | 必须在 AMS binder 已注入后；幂等 |
| `handleStartActivity(code, data, reply, flags)` | Parcel 解包 → 改写 → `transact` → 解析结果 → 可能 fold-retry | 见下方顺序约束 |
| `trace(msg)` | 写 `debug-trace.log` | **跨进程可见**（绝对路径 sink） |
| `traceStartResult(reply, label): Int?` | 从 reply Parcel 读 `result int` | `reply == null` 时返 null（不是 0） |
| `describeBundle(bundle)` | 日志用：Bundle 摘要 | 最多列 20 个 key |
| `findRemoteBinder(proxy)` | 从代理对象反射取 `mRemote` | 沿父类查找 |

### `handleStartActivity` 的顺序（不可换）

1. **解析出 `intent`**；`component` 已是本容器 stub 且带 `TARGET_PACKAGE` ⇒ **`not rewritten`**，原样转发
2. **`rewriteGuestStartIntent(intent)`**：null ⇒ `not rewritten`
3. **`ntCleared`**：若带 `FLAG_ACTIVITY_NEW_TASK` 则**清掉**（只在 `REWRITTEN` 分支生效）
4. **`transact`** → `traceStartResult` 拿 `result`
5. **`result == 0 || 3`** ⇒ `proxy.onGuestStarted?.invoke(stubClass)` + `trace("hook guest-start-result ...")`
6. **`result == 3`** ⇒ `alternateStandardStub` 换 stub 重投一次（**独立 reply parcel**，只把 `result` 覆写回调用方的 reply）

## 偏差登记

| 偏差 | 内容 | 判定 | 观测 |
| --- | --- | --- | --- |
| **`ntCleared` 只清 `NEW_TASK`，不清 `SINGLE_TOP`/`CLEAR_TOP`** | 那两类由 `clearSingleTopSemantics()` 在改写时处理 | 必要偏差 | `origFlags=` vs `flags=` |
| **retry 用独立 reply parcel** | 调用方的 reply 布局不能动，只覆写 `result` int | 必要偏差 | `retry->...` 日志 |
| **`trace` 而非 `DiagnosticsHolder.stage`** | 本类跑在 guest 进程，`stage` 会落 `Noop` 被丢弃 | **必要偏差**（实测） | `debug-trace.log` 有、`checks.log` 无 |
| **跨包启动门（S3，2026-12-15）** | `not rewritten` 分支：guest 显式启动「宿主用户安装包」且不在该 guest 的 `visibleHostPackages` → 抛 `GateActivityNotFoundException`（`ActivityNotFoundException` 子类，消息 `...; not installed in sandbox`）；**必须穿透 `transact` 的 fallback-original 抛回调用方**（否则回落真实 AMS，真实宿主应用会被拉起）。有虚拟包时先走 `rewriteGuestStartIntent`（虚拟包优先） | 必要偏差 | `start denied: hidden host package ...` / `start denied -> propagate to caller` |

## 约束与坑

1. **必须和 `ActivityManagerProxy` 同时挂 `onGuestStarted`** —— `check-injection-points.mjs` 只能查"字段有没有被赋值"，**查不出"调用点漏没漏"**。
2. **`onGuestStarted` 只在 `result == 0 || 3` 时调**；失败时不标记 stub ⇒ 不泄漏（这是有意的：选时标记一旦启动失败就是永久泄漏）。
3. **`code=3` 也可能出现在 `not rewritten` 路径**（容器重复启动同一 stub 时）；**fold-retry 只在 `REWRITTEN` 分支**，两者不要混。
4. **`trace()` 是跨进程唯一可用的通道**：本类不能用 `DiagnosticsHolder`，也不能只写 `checks.log`。
5. **Parcel 布局随 AIDL 版本变**：`args` 的 index 靠"第一个 `Intent` 类型"动态定位，不要硬编码下标。
6. **改写失败必须原样转发**：`rewriteGuestStartIntent` 返回 null 时不要抛异常，也不要返回假结果 —— 让 guest 的目标落回系统（落到容器外）比"假装启动"可诊断。
