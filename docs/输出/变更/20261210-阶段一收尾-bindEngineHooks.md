# 变更计划：阶段一收尾 —— `bindEngineHooks()` 落地

> 日期：2026-12-10 ／ 状态：**计划已就绪，等确认后执行**
> 关联：`docs/archive/已完成计划-2026-12/计划-重构阶段一-钩子注入收敛与启动链拆分.md` §1.1、`记录-交接-20261210.md`
> 依据规则：AGENTS.md「大量精确修改前必须落盘修改计划」（改动 ≥3 文件 ⇒ 触发）

---

## 一、目标

一句话：**把 stash 里已写完但未验证的 `bindEngineHooks()` 落到 `552280b` 之上并验证"零行为影响"**。

**注意口径（用户 2026-12-10 明确）**：镜像文档的行号**不要求每时每刻精确**，**只在重要开发阶段核对一次**；
镜像文档的价值是**语义描述正确**，代码不动就不必跟着更新。所以本计划**不把行号检查接进 CI**
（那样会把"文档还在描述旧代码"这种无害状态变成红），只修正工具的假错并降级为阶段性本地工具。

不做的事：不动 `ActivityBinderWrap` 的 raw-binder 结构；不动 4 个受 Step 顺序约束的注入；不动 golden 判据本身；不改 `module-test.yml`。

---

## 二、影响范围

| # | 文件 | 仓库 | 改动类型 |
| --- | --- | --- | --- |
| 1 | `core/virtualization/.../engine/VirtualEngine.kt` | `_ref/ShitJumpingVM` | **修改**（stash pop 恢复，+66/−53） |
| 2 | `tools/lint/check-doc-lines.mjs` | 主仓库 | **新增**（从 `tools/tmp/` 移入并改口径；**只作阶段性本地工具，不进 CI**） |
| 3 | `docs/代码镜像/core/virtualization/engine/VirtualEngine.md` | 主仓库 | **修改**（Step 表 + 函数表 + 偏差登记） |
| 4 | `docs/archive/已完成计划-2026-12/计划-重构阶段一-钩子注入收敛与启动链拆分.md` | 主仓库 | **修改**（§1.1 的「8 个注入点」改为「4 收 / 4 留」；§七 补「行号只在阶段末核对」） |
| 5 | `STATUS.md` | 主仓库 | **修改**（阶段一状态 + 容器 sha） |
| 6 | `docs/输出/记录/记录-交接-20261210.md` | 主仓库 | **新增**（已完成） |
| 7 | `AGENTS.md` §交接要点 | 主仓库 | **修改（可选）**：顶部加一行「最新交接见 `docs/输出/记录/记录-交接-20261210.md`」。旧交接 `记录-交接-20261127.md` 已在 archive 且自带「已归档」标注，**不动** |

**不动 `module-test.yml`**：行号不精确是常态，CI 钉它会把「文档还在描述旧代码」这种无害状态变成红 —— 与「镜像文档保持语义正确即可」的口径冲突。

---

## 三、逐文件 diff 预览

### 3.1 `VirtualEngine.kt`（= stash 内容，不手写）

完整 diff 由命令生成，不手工抄：

```powershell
git -C _ref/ShitJumpingVM stash show -p 'stash@{0}' > docs/输出/变更/20261210-阶段一收尾.actual.diff
```

结构摘要（已逐行读过）：

```diff
@@ initialize() @@
-            val amProxy = ActivityManagerProxy.activeInstance
-            hookStage("bind-begin proxy=${amProxy != null}")
-            amProxy?.stubAllocator = { ... }
-            amProxy?.onGuestStarted = { ... }
-            binderProxyManager.setGmsRouter(serviceManager.gmsManager)
-            systemServiceProxyManager.setGmsRouter(serviceManager.gmsManager)
+            bindEngineHooks()

@@ 新函数（hookError 之后） @@
+    private fun bindEngineHooks() {
+        val amProxy = ActivityManagerProxy.activeInstance
+        hookStage("bind-begin proxy=${amProxy != null}")
+        amProxy?.stubAllocator = { ... }          // 逐字照搬
+        amProxy?.onGuestStarted = { ... }         // 逐字照搬
+        binderProxyManager.setGmsRouter(serviceManager.gmsManager)
+        systemServiceProxyManager.setGmsRouter(serviceManager.gmsManager)
+    }
```

**预期行为等价**：只是把 4 段赋值挪进一个私有函数并在同一位置调用；`hookStage` 文案、`?.let` 语义、调用顺序全部不变。

### 3.2 `tools/lint/check-doc-lines.mjs`（新文件，含两处口径修正）

```diff
-function findDocLine(name) {
-  for (const line of lines) {
-    if (!line.trim().startsWith('|')) continue;
-    if (!line.includes(name)) continue;        // ← 撞上描述性引用
-    const cells = line.split('|').map((c) => c.trim());
-    for (const c of cells) {
-      if (/^\d+$/.test(c)) return parseInt(c, 10);   // ← 取行内第一个数字
-    }
-  }
-}
+function findDocLine(name) {
+  for (const line of lines) {
+    if (!line.trim().startsWith('|')) continue;
+    const cells = line.split('|').map((c) => c.trim());
+    // 只认「函数名那一格」：去掉反引号后以 `name(` 开头
+    const idx = cells.findIndex((c) => c.replace(/`/g, '').startsWith(`${name}(`));
+    if (idx < 0) continue;
+    // 取该格之后的第一个纯数字单元格（列顺序：函数 | 行 | … 或 层 | 函数 | 行 | …）
+    for (let i = idx + 1; i < cells.length; i++) {
+      if (/^\d+$/.test(cells[i])) return parseInt(cells[i], 10);
+    }
+  }
+  return null;
+}
```

另一处：

```diff
-  const ok = actual !== null && documented !== null && actual === documented;
-  if (!ok) stale++;
+  // 文档未收录该函数（如 initialize 只出现在 Step 表里）⇒ 跳过，不算失败
+  if (actual !== null && documented === null) continue;
+  const ok = actual === documented;
+  if (!ok) stale++;
```

### 3.3 `docs/代码镜像/.../VirtualEngine.md`

三处：

```diff
 | **5.5** | `BinderProxyManager.installAllProxies()` | **`ActivityManagerProxy.activeInstance` 在这一步才被 set** |
-| **5.5 之后** | **注入 `stubAllocator` / `onGuestStarted`** | ✅ 正确位置；放 Step 3 会静默失败（2026-12-10 实测） |
-| 5.6 / 5.7 | GMS router 接到 AM proxy / SystemServiceProxy | — |
+| **5.5 之后** | **`bindEngineHooks()`**：`stubAllocator` / `onGuestStarted` / GMS 两条 router 一次绑完 | ✅ 正确位置；放 Step 3 会静默失败（2026-12-10 实测） |
+| 5.6 / 5.7 | （已并入 `bindEngineHooks()`） | — |
```

```diff
 | `hookError(msg, cause)` | 1347 | 同上，error 级 |
+| `bindEngineHooks()` | <新行号> | **唯一的钩子绑定入口**：4 项一次绑完 | 必须晚于 Step 5.5；4 项不能收的见「约束与坑」第 1 条 |
```

```diff
 ## 约束与坑

 1. **注入点必须在 Step 5.5 之后**：...
+   **8 个注入点里只有 4 个能收进 `bindEngineHooks()`**：
+
+   | 注入 | 收进？ | 原因 |
+   | --- | --- | --- |
+   | `stubAllocator` / `onGuestStarted` | ✅ | 只依赖 `activeInstance`，Step 5.5 之后即可 |
+   | 2 × `setGmsRouter` | ✅ | 只依赖 `serviceManager.gmsManager` |
+   | `DiagnosticsHolder.install` | ❌ 留原位 | 必须最早，否则之前的 `stage` 全丢 |
+   | `ActivityBinderWrap.install` | ❌ 留原位 | 必须在 AMS binder 注入之前 |
+   | `contentResolverProxy.install` | ❌ 留原位 | Step 6，依赖 `serviceManager` 已就绪 |
+   | `ActivityThreadHook.install` | ❌ 留原位 | Step 15，必须晚于全部 service/proxy |
```

### 3.4 计划文档 §1.1

```diff
-**8 个注入点及其依赖**：
+**8 个注入点及其依赖**（**2026-12-10 实测后修正：只有前 4 项收进 `bindEngineHooks()`**）：
+
+> 后 4 项受 Step 顺序约束，留在 `initialize()` 原位 —— 一次性搬完会破坏"最早 / 最晚"的时序，
+> 那不是收敛而是回归。判据见 `VirtualEngine.md`「约束与坑」第 1 条。
```

---

## 四、风险

| # | 风险 | 影响 | 缓解 |
| --- | --- | --- | --- |
| 1 | pop 后 `initialize()` 行数变化 ⇒ 文档行号漂移 | 文档行号过期（**按新口径不算缺陷**） | 只在阶段核对时用 `check-doc-lines.mjs` 对一次；`bindEngineHooks` 位于文件后部，`initialize` 之前的函数行号不受影响 |
| 2 | `check-injection-points` 在私有函数里赋值可能不被识别 | CI 红 | 它扫整个文件、不限定 `initialize` 范围；pop 后**先本地复跑**，绿了才提交 |
| 3 | 新基线本身漏条目 ⇒ `pickLatestGolden()` 选它后 MISSING 报红 | 误判「行为回归」 | 采集后**先本地跑 `check-golden-contract`** 确认 12 条齐全，再入库 |
| 4 | 重采基线与旧基线在同一条 B 类行上不同（`tasks=N`） | 误判 | A 类 12 条逐条比；B 类只记录（计划 §五 B 类判据） |

---

## 五、回退方案

| 步骤 | 命令 |
| --- | --- |
| 撤容器改动 | `git -C _ref/ShitJumpingVM stash pop` 之前先记 `git stash list`；要还原：`git -C _ref/ShitJumpingVM checkout -- core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/VirtualEngine.kt` |
| 撤容器提交 | `git -C _ref/ShitJumpingVM reset --hard 552280b` |
| 撤主仓库提交 | `git revert <sha>` |
| 重新取回 stash | 若 pop 后想重新 stash：`git -C _ref/ShitJumpingVM stash push -m 'wip-bindEngineHooks' <file>` |

---

## 六、验证方法（命令 + 判据）

### 6.1 本地（毫秒级）

```powershell
# 容器侧
git -C _ref/ShitJumpingVM stash pop
node tools/lint/kotlin-lint.mjs _ref/ShitJumpingVM/core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/VirtualEngine.kt
node tools/lint/check-imports.mjs _ref/ShitJumpingVM/core _ref/ShitJumpingVM/app _ref/ShitJumpingVM/feature
node tools/lint/check-injection-points.mjs _ref/ShitJumpingVM

# 文档侧（改完后应输出「行号全部一致」）
node tools/lint/check-doc-lines.mjs docs/代码镜像/core/virtualization/engine/VirtualEngine.md `
  _ref/ShitJumpingVM/core/virtualization/src/main/java/com/nextvm/core/virtualization/engine/VirtualEngine.kt
```

**判据**：`check-injection-points` 仍输出「2 个回调全挂」；`kotlin-lint` / `check-imports` 退出码 0。
`check-doc-lines` **只作阶段核对**：输出「行号全部一致」是加分项，不是提交前置条件（文档未收录的函数跳过，不再报假错）。

### 6.2 一次 `module-test`（验证两条**已存在**的 CI 检查）

```powershell
node tools/release/gh-api.mjs --dispatch module-test.yml main
```

**判据**：`fast-checks` 里 `check-injection-points`、`check-golden-contract` 两个 step 绿。
（这两条都晚于最近一次 `module-test`（`9d3e87d`），**从没在 CI 里跑过** —— 本次顺带补上这个缺口。）

### 6.3 真机（批 B，本轮之后）

```powershell
node tools/release/gh-api.mjs --dispatch container-build.yml main
# 装包 → 采 golden（tools/golden/collect-device-golden.mjs）→ 与 baseline-552280b.txt 逐条比
```

**对照基线（已核对）**：`docs/现状/golden/baseline-552280b.txt`（143 行，12/12 契约，与设备当前 APK 同 sha256）。
**不要**用 `baseline-507e49f.txt` 作对照 —— 它缺 3 条（`guest-started` / `adopt-scan` / `adopted-orphan`），
原因是那一轮 `hookStage` 还没双写，**不是回归**（详见 `记录-交接-20261210.md` §6.1）。

**装包纪律**：只装容器 APK（`install -r`，签名固定可覆盖）；**guest 一律容器内装**（`CmdReceiver INSTALL`），
**不 `adb install` 到宿主侧**。容器内已有 `com.sandbox.probe` / `com.sandbox.probe.p2` / `mark.via` 三个实例，
采集**不需要新装任何 guest 包**。

**判据**：

1. 新基线 **A 类 12 条契约齐全**，且与 `baseline-552280b.txt` 的 A 类行**逐条相等**（B 类只记录）；
2. `hook.bind-begin` / `bind-stubAllocator` / `bind-onGuestStarted` 仍各 **8 处**；
3. 真机 `X1` / `X2` / `X3` 三项不回归。

---

## 七、执行顺序

1. `stash pop`（基提交 = HEAD，无冲突）→ 本地四项静态检查；
2. 修 `check-doc-lines.mjs` 并移入 `tools/lint/`（阶段性工具，**不改 CI**），本地复跑一次作参考；
3. 同步镜像文档 / 计划 §1.1 / STATUS（**以语义为准**，行号不追求逐次精确）；
4. 提交容器（纯搬迁，一个 commit）+ 提交主仓库（工具 + 文档）；
5. `module-test` dispatch 一次，只确认两条既有检查在 CI 路径下绿；
6. 记 `实际变更`（`.actual.diff`）到本文件末尾。
