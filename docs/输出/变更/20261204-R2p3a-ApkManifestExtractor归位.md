# 变更：R2′-3a —— APK 清单解析归位到 `core:apk`（2026-12-04）

## 目标

把 `PackageManagerProxy.parseApkDirect` 里约 130 行的 `AndroidManifest.xml` 解析逻辑
搬到 `core:apk`（`ApkManifestExtractor`），让"解析 APK"这件事只有一个归属地；
`PackageManagerProxy` 只保留 PM 侧职责（构造 Android 对象、补签名、写缓存）。

## 影响范围

| 文件 | 类型 | 变化 |
| --- | --- | --- |
| `core/apk/.../ApkManifestExtractor.kt` | **新增** | 219 行（`ManifestExtract` / `ManifestComponent` 数据类 + XML 状态机 + `resolveComponentName`） |
| `core/binder/.../proxy/PackageManagerProxy.kt` | 修改 | 解析段 → 一次 `extract()` 调用；抽出 `extractSignatures`；删无调用者的 `resolveClassName`；860 → 792 行 |
| `core/binder/build.gradle.kts` | 修改 | +1 行：`implementation(project(":core:apk"))` |
| `docs/代码镜像/core/apk/ApkManifestExtractor.md` | **新增** | 镜像文档 |

**净变化**：+302 / -165。

## 逐文件 diff 预览

### 1. `core:binder` 的依赖

```diff
     implementation(project(":core:model"))
     implementation(project(":core:common"))
+    implementation(project(":core:apk"))
```

**为什么加**：`PackageManagerProxy` 之前**自己实现**了 manifest 解析，因为 `core:binder`
（顶层）不依赖 `core:apk`。加上这条依赖后，解析职责可以归位。

### 2. `parseApkDirect` 的替换

```diff
     private fun parseApkDirect(app: VirtualApp) {
         try {
-            val am = android.content.res.AssetManager::class.java.getDeclaredConstructor().newInstance()
-            val addAssetPath = ...
-            addAssetPath.invoke(am, app.apkPath)
-            val parser = am.openXmlResourceParser("AndroidManifest.xml")
-            var packageName = app.packageName
-            ... 约 100 行 XML 状态机 ...
-            ... 构造 PackageInfo / ApplicationInfo / ActivityInfo[] ...
-            ... 内联签名提取 ...
+            val extract = ApkManifestExtractor.extract(app.apkPath) ?: return
+            val info = PackageInfo().apply { ... }
+            val appInfo = ApplicationInfo().apply { ... }
+            info.applicationInfo = appInfo
+            info.activities = extract.activities.mapTo(...) { ... }.toTypedArray()
+            info.services = ...
+            info.providers = ...
+            info.requestedPermissions = extract.permissions.toTypedArray()
+            extractSignatures(app.apkPath, extract.packageName, info)
             packageInfoCache[extract.packageName] = info
```

### 3. 新增 `extractSignatures`（从内联抽出，逻辑不变）

```kotlin
private fun extractSignatures(apkPath: String, packageName: String, info: PackageInfo) {
    // GET_SIGNING_CERTIFICATES → 回落 GET_SIGNATURES → 都失败只记日志
}
```

### 4. 删除 `resolveClassName`

解析搬走后它**无调用者**（已 grep 确认），删除（-9 行）。

## 风险

| 风险 | 评估 | 缓解 |
| --- | --- | --- |
| `parseApkDirect` 无调用者 ⇒ 改动零行为风险 | ✅ | 该函数 2026-09-26 起就没有调用者 |
| `core:binder → core:apk` 是否形成循环 | ✅ 无：`core:apk` 只依赖 `model`/`common` | `check-imports` 通过（202 文件 444 类型） |
| 顺带的行为修正（`cookie == 0` 检查）会改变行为 | ⚠️ 但**是修正**：原代码 cookie 为 0 时不检查，`openXmlResourceParser` 会抛或读到错内容 | 已在镜像文档「偏差登记」#2 记录 |
| `theme` 默认值变化（`""` → `"unknown"`） | 低 | 无调用者，且 `"unknown"` 更明确 |
| 解析结果与原来是否逐字等价 | ⚠️ 需要证明 | 见下「验证」 |

### 等价性说明（与规则 10 相关）

**不是纯搬迁，是"合并两份实现"**：

| 维度 | 原 `parseApkDirect` | 原 `ApkParser` | 新 `ApkManifestExtractor` |
| --- | --- | --- | --- |
| packageName/versionCode/versionName | ✅ | ✅ | ✅ |
| minSdk/targetSdk | ❌ | ✅ | ✅（采用 ApkParser） |
| applicationClassName | ❌ | ✅ | ✅ |
| **appThemeResId** | ✅ | ❌ | ✅（保留） |
| activity **theme** | ✅ | ❌ | ✅（保留） |
| provider **authority** | ✅ | ❌ | ✅（保留） |
| receivers | ❌ | ✅ | ✅ |
| mainActivity（MAIN+LAUNCHER） | ❌ | ✅ | ✅ |
| `cookie == 0` 检查 | ❌ | ✅ | ✅（修正） |

⇒ **取两者的并集**。对 `parseApkDirect` 而言是"增强"（多了 minSdk/receivers/mainActivity），
对 `ApkParser` 而言是"未来可复用"。

## 回退

```powershell
git -C _ref/ShitJumpingVM revert 7dc6dc8
```

## 验证

| 层 | 判据 | 结果 |
| --- | --- | --- |
| 静态 | `kotlin-lint` | ✅ 13 文件通过 |
| 静态 | `check-imports` | ✅ 202 文件 / 444 类型 |
| 混合 | 括号平衡 | ✅ 178/178、390/390 |
| 编译 | `module-test` 的 `:core:apk` + `:core:binder` | ⏳ 已触发 |
| 真机 | 探针 107 项不变 | ⏳ 待验（`parseApkDirect` 无调用者，理论上不可能有变化） |

## 不在本批

| 项 | 原因 |
| --- | --- |
| **与 `ApkParser` 合并**（消除最后一份重复的 XML 循环） | `core:apk` **零测试**（连 `testImplementation` 都没配）；改 `ApkParser`（UI 列表在用）等于裸奔 → **先配 Robolectric 测试**（R2′-3c，待建） |
| 让 `parseApkDirect` 重新被调用 | 需要先确认 `VirtualPackageManagerService` 是否覆盖所有场景（见另一份调研） |
| `resolveComponentName` 去重 | `ApkParser` 里还有一份等价的，等 R2′-3c 一并处理 |
