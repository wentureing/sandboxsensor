# 变更：注册表收束 Step 1 —— `getInstanceForPid(myPid())` → `currentGuestPackage()`

- 日期：2026-12-06
- 触发：用户决策「先解决多重实现缺陷，再解决通知转发缺陷」
- 上游计划：`docs/archive/已完成计划-2026-12/计划-新一轮重构-注册表收束与代理拆分.md` R1 步骤 1.1

---

## 一、目标

消除"自进程 identity"的第二份实现（`pidToInstance` + `getInstanceForPid`），
改用 `d0f49ed` 已落地的 **`currentGuestPackage()`**（进程名派生，零同步、已验证可靠）。

---

## 二、影响范围

| 文件 | 改动类型 | 处数 |
| --- | --- | --- |
| `core/binder/.../proxy/SystemServiceProxyManager.kt` | 修改 | **26 处单行替换** |

**不改**：`ContentResolverProxy.getInstanceForPid` / `VirtualMultiProcessManager.getInstanceForPid`
（前者 0 调用，后者留给真正的"跨进程查调用者"场景，本轮不动）。

---

## 三、逐处 diff 预览

```diff
-            val instanceId = manager.getInstanceForPid(android.os.Process.myPid())
+            val instanceId = manager.currentGuestPackage()
```

**26 处完全同形**（grep 确认无变体）。缩进层次不同（有的 8 空格，有的 12/16/20），
替换只动 `manager.getInstanceForPid(android.os.Process.myPid())` 这一段，保持缩进不变。

---

## 四、语义对照（为什么等价）

| 维度 | 旧 | 新 |
| --- | --- | --- |
| 数据来源 | `pidToInstance[myPid()]` —— **该表从未被写入** ⇒ 恒 `null` | `Application.getProcessName()`（guest 进程名已被 `setArgV0` 改成 guest 包名） |
| guest 进程 | `null`（下游 `?: "v"` 兜底） | `com.sandbox.probe`（真实值） |
| 主进程 | `null` | `null`（`currentGuestPackage()` 显式返回 null） |
| 跨进程查询调用者 | 不支持 | 不支持（本轮不引入） |

**⇒ 单实例场景下 `instanceId ≡ packageName`**（`instanceId` 是 `<pkg>_<ts>`，多实例已暂停）。
在 26 处的用途（channel id 前缀、tag 前缀、日志标识）里，用包名与用 instanceId **等价**：
两者都唯一标识"这个 guest"，只是不含安装时间戳。

---

## 五、风险

| # | 风险 | 评估 |
| --- | --- | --- |
| 1 | 多实例恢复后 tag/channel 会撞（同包两实例都用 pkg） | **已知限制**，与"多实例暂停"一致；届时改用 `VirtualCallerResolver.currentInstanceId()`（需引入 `virtualPm` 依赖） |
| 2 | 主进程行为变化 | **无**（`currentGuestPackage()` 在主进程返回 null，与旧值相同） |
| 3 | 下游 `?: "v"` 兜底 | **不再触发**（值非 null），前缀从 `v_` 变成 `<pkg>_` —— **这正是修复目标** |

---

## 六、回退方案

```powershell
git -C _ref/ShitJumpingVM revert <本提交sha>
```

或单文件恢复：

```powershell
git -C _ref/ShitJumpingVM checkout <前一提交sha> -- core/binder/src/main/java/com/nextvm/core/binder/proxy/SystemServiceProxyManager.kt
```

---

## 七、验证方法

| # | 命令 | 判据 |
| --- | --- | --- |
| T0 | `node tools/lint/kotlin-lint.mjs <proxy 目录>` | 通过 |
| T0 | `node tools/lint/check-imports.mjs core app feature` | 通过 |
| T1 | `grep -c 'getInstanceForPid(android.os.Process.myPid())'` | **0** |
| T2 | `module-test`（`:core:binder`） | 绿 |
| T3 | 真机：装新包 → 跑探针 → 查 `debug-trace.log` 里 channel/tag 前缀 | 前缀为 `<pkg>_` 而非 `v_` |
| T4 | 真机：两个 guest 发同 tag 通知 | 互不覆盖（需先有第二个 guest） |

---

## 八、实际变更（2026-12-06 执行）

**比计划多了 3 处**：调研中发现 `isVirtualCall` / `isVirtualCallOrArgs` / `getInstanceForPid`
**三者同样依赖 `pidToInstance`**（空表），属于同一个缺陷族，一并修。

| # | 位置 | 改前 | 改后 |
| --- | --- | --- | --- |
| 1 | **26 处**调用点 | `manager.getInstanceForPid(android.os.Process.myPid())` | `manager.currentGuestPackage()` |
| 2 | `isVirtualCall(callingPid)` | `pidToInstance.containsKey(callingPid)`（恒 false） | 先查表；`callingPid == myPid()` 时退回 `currentGuestPackage() != null` |
| 3 | `isVirtualCallOrArgs(callingPid, args)` | 表查 + `virtualPackages.contains`（双空表） | 复用 `isVirtualCall` + 参数串 `== self` 兜底 |
| 4 | `getInstanceForPid(pid)` | `pidToInstance[pid]`（恒 null） | `pid == myPid()` 时返回 `currentGuestPackage()` |
| 5 | **新增测试** `SystemServiceProxyManagerIdentityTest.kt` | — | 5 个用例，固定"空表 + 无 Android 运行时"下的降级行为 |

### 新增测试的 5 个用例

| 用例 | 固定的行为 |
| --- | --- |
| `currentGuestPackage degrades to null without android runtime` | 拿不到进程名返回 null，不抛 `NoClassDefFoundError` |
| `isVirtualPackage is false for any name when tables are empty` | 空表不误判 true |
| `getInstanceForPid is null for unregistered pid` | 未注册 pid 返回 null |
| `rewriteSelfPackage leaves non-self strings untouched` | 不改写非 self 字符串 |
| `registered package is virtual` | `registerVirtualApp` 之后 `isVirtualPackage` 必须返回 true（**反向证明"表从未被填"这一论断**） |

### 没做的（按用户决策）

| 项 | 原因 |
| --- | --- |
| 删 `pidToInstance` 表本身 | `getDeviceProfileForPid` 仍读它（4 处），而 `deviceProfiles` 属"暂不实现" |
| `instanceToPackage` / `packageToSlot` 收束 | `getSlotForInstance` 仍用，等槽位缺陷一起处理 |
| `ContentResolverProxy.isVirtualPackage`（0 调用） | 同属 R1 步骤 1.5，下一批 |
| `BinderProxyManager.virtualApps` 降 `Set` | R1 步骤 1.4，下一批 |

