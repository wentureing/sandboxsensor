# ApkManifestExtractor.kt —— APK 清单提取

> 代码：`core/apk/src/main/java/com/nextvm/core/apk/ApkManifestExtractor.kt`
> 新增：2026-12-04（R2′-3a，把 `PackageManagerProxy.parseApkDirect` 的解析段归位到 `core:apk`）
> 调用方：`PackageManagerProxy.parseApkDirect`（**当前无调用者**，见下）
> 同模块兄弟：`ApkParser`（UI 列表用，**尚未合并**，见「约束与坑」6）

## 职责

从 APK 的 `AndroidManifest.xml` 提取**结构化清单数据**（`ManifestExtract`）：包名、版本、SDK、
Application 类名与 theme、四类组件（activity/service/provider/receiver）、权限、启动 Activity。

**不负责**：
- 构造 Android 运行时对象（`PackageInfo` / `ApplicationInfo` / `ActivityInfo[]`）—— 那是调用方的事
- 提取签名（`getPackageArchiveInfo`）—— 属于 PM 侧，见 `PackageManagerProxy.extractSignatures`
- 判断 APK 是否可安装 / 解析 ABI / 读取图标—— 属于 `ApkParser` 的其它职责

**为什么不用 `PackageManager.getPackageArchiveInfo`**：它会触发 AconfigFlags 初始化并读
`/vendor/etc/aconfig_flags.pb`，在虚拟环境里 ENOENT。这里走 `AssetManager.addAssetPath` +
`openXmlResourceParser`，不依赖系统包扫描。

## 函数

| 函数 | 签名 | 作用 / 前提 |
| --- | --- | --- |
| `extract` | `fun extract(apkPath: String): ManifestExtract?` | 唯一入口。失败（打不开 APK / 无 package 名）返回 `null`，**不抛** |
| `resolveComponentName` | `internal fun resolveComponentName(packageName: String?, name: String): String` | `.Foo` / `Foo` 补全成全限定名；与 `ApkParser.resolveComponentName` **行为等价** |

私有：`parse(parser: XmlPullParser): ManifestExtract?`（XML 状态机）。

## 数据类

| 类型 | 字段 |
| --- | --- |
| `ManifestComponent` | `name` / `theme`（0 表示未声明）/ `authority`（仅 provider 有） |
| `ManifestExtract` | `packageName` / `versionCode` / `versionName` / `minSdk` / `targetSdk` / `applicationClassName` / `appThemeResId` / `activities` / `services` / `providers` / `receivers` / `permissions` / `mainActivity` |

## 偏差登记

| # | 偏差 | 类型 | 说明 |
| --- | --- | --- | --- |
| 1 | 用 `AssetManager.addAssetPath` + `openXmlResourceParser` 而非 `PackageManager` | **必要** | 规避 AconfigFlags 的 `/vendor/etc/aconfig_flags.pb` ENOENT（虚拟环境里必然失败） |
| 2 | **检查 `cookie == 0`** 并返回 null | **必要（修正）** | 原 `PackageManagerProxy.parseApkDirect` **没有**检查 cookie；cookie 为 0 时 `openXmlResourceParser` 会抛或读到错内容 |
| 3 | `mainActivity` 回落 `activities.firstOrNull()` | 继承 `ApkParser` | 无 MAIN+LAUNCHER 的 APK（纯 service 包）也要有个"入口"，取第一个 activity |
| 4 | `versionName` 默认 `"unknown"`、`versionCode` 默认 0 | 继承 `ApkParser` | 原 `parseApkDirect` 默认 `""` / 0；统一取 `ApkParser` 的语义（更明确） |
| 5 | 同时收 `theme` 与 `authority` | **合并** | `ApkParser` 有 theme 无 authority，`parseApkDirect` 有 authority 无 theme；合并后两者都有 |
| 6 | **空名字 / 空包名时原样返回** | **修正** | 上游两份实现在空名字时会拼出 `"pkg."` 这种垃圾值；合并时收口。无调用者受影响（`parseApkDirect` 自 2026-09-26 起没有调用者） |

## 约束与坑

1. **依赖 Android 运行时**（`AssetManager` / `XmlResourceParser`）⇒ XML 解析部分**不能用 host JVM 单测**。
   已有测试只覆盖**纯逻辑** `resolveComponentName`（`ApkManifestExtractorTest`，7 个用例）。
   XML 解析要 Robolectric + fixture APK，见「约束与坑」6。
2. **`parse` 的参数类型必须是 `XmlResourceParser`**，不能写成 `XmlPullParser` ——
   `getAttributeResourceValue` 是 `AttributeSet` 的方法，只有前者同时继承两者。
   写成后者会 `Unresolved reference`（2026-12-04 实际踩过，CI `compile-app` 报错）。
3. `AssetManager` 用**反射构造**（`getDeclaredConstructor().newInstance()`）—— 隐藏 API，
   依赖 `@Suppress("DiscouragedPrivateApi")`，Android 大版本升级时需复核。
4. **必须 `finally` 关闭** `parser` 与 `assetManager`，否则泄漏 fd（每次解析一个 APK）。
5. `getAttributeResourceValue(ANDROID_NS, "theme", 0)` 返回的是**资源 ID**，不是字符串；
   在**没有 Resources 上下文**的地方无法解析成实际主题，只能原样带出（这是 `parseApkDirect` 的原行为）。
6. `provider` 的 `authority` 用 `getAttributeValue(null, "authorities")`（**无 namespace**），
   `android:authorities` 与 `authorities` 两种写法都要靠不带 namespace 才读到。
7. **尚未与 `ApkParser` 合并**：`ApkParser.parseApkManifestDirect`（155 NLOC / CCN 33）里还有一份
   等价的 XML 循环（差异：它的 `ApkInfo` 还要 `nativeLibs` / `is64Bit` / `apkSizeBytes`）。
   合并前提是**XML 解析要有 Robolectric 测试 + fixture APK**（现在只有纯逻辑测试）。
   计划见 `计划-重构阶段任务总表.md` 的 R2′-3c。
8. **`PackageManagerProxy.parseApkDirect` 当前无调用者**（2026-09-26 `7247831` 起）；
   本模块抽取的是它的"解析段"，函数本身作为「从 APK 重建 packageInfo」的兜底保留。
