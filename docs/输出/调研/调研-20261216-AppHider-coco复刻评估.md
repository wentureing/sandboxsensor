# 调研：installcoco/AppHider（「应用隐藏大师」同名外观仿作）评估（2026-12-16）

> 仓库：https://github.com/installcoco/AppHider（浅克隆在 `_ref/AppHider-coco`，HEAD `2f5fbed`）
> 触发：用户「它似乎是有人复刻 gaia」——检查它是不是 Gaia（应用隐藏大师）的虚拟化复刻
> 结论先说：**不是**。它只是同名/同外观的「隐藏 app 图标」demo，**没有虚拟化/多开**，也**没有 WebView 相关代码**。

## 一、它是什么

- README 自称「应用隐藏大师 (AppHider)」：**伪装成计算器**的隐藏工具；三种入口（密码 + `=`；连点标题 5 次；拨号盘 `*#*#1234#*#*`）；隐藏空间（深色网格）；4–6 位 PIN（Keystore）+ 指纹；错 5 次锁 30s；Room 存隐藏列表。
- 技术栈：Kotlin 100%、Compose M3、Hilt、Room、DataStore、Android Keystore AES/GCM、BiometricPrompt；minSdk 24 / targetSdk 34；MVVM + Clean Architecture（`domain/usecase`、`data/repository`、`ui/*`、`service/*`）。

## 二、隐藏机制：README 与实现**不一致**

| 来源 | 说法 | 代码实况 |
| --- | --- | --- |
| README | `activity-alias` 预注册 20 槽（MAIN/LAUNCHER）+ `setComponentEnabledSetting` 动态启停 | **代码里没有 `setComponentEnabledSetting` 调用**（`git grep` 零匹配）；Room 实体有 `aliasSlotIndex` 字段但未使用 |
| 代码（实装） | —— | `AppRepositoryImpl` 用 **`DevicePolicyManager.setApplicationHidden(adminComponent, pkg, true/false)`**（`hideApp`/`unhideApp`/`BootReceiver` 全走它）；`DeviceAdminReceiver` + `AdminActivationScreen` 只为激活 device admin |
| 权限前提 | README 说「无需设备管理员」 | 实际 `setApplicationHidden` **要求 Device Owner / Profile Owner（或 delegated 权限）**；代码只有 `isAdminActive(adminComponent)`（普通 device admin 激活），**没有** `setProfileOwner`/`setDeviceOwner`/`isDeviceOwnerApp` → 普通安装下该 API 会 SecurityException（需先把自身设为 DO/PO，手机要 adb/恢复出厂设置） |

- 启动隐藏应用：`getLaunchIntentForPackage(pkg)` + `startActivity`（普通启动，不是容器内启动）。
- 其它：`BootReceiver` 用 `setApplicationHidden` 复核；"Rewrite app hiding mechanism and redesign UI" 是唯一提交。

## 三、是不是 Gaia 的复刻？——**不是同一路线**

| | Gaia（真实的应用隐藏大师 `com.app.hider.master.pro.cn`） | installcoco/AppHider |
| --- | --- | --- |
| 性质 | 虚拟化/多开**容器**（guest 跑在容器进程：LoadedApk patch、PM/AM 代理、VirtualContext、路径重定向、WebView 处理） | 普通 app：伪装计算器 UI + 隐藏空间列表 + 密码锁 |
| 隐藏方式 | 容器内多开 + 应用隐藏 | `DevicePolicyManager.setApplicationHidden`（需 DO/PO，普通装不可用）/ README 声称的 alias（未实现） |
| 被隐藏 app | 在容器内以 guest 身份运行（有 WebView 问题） | 就是系统里真实 app；隐藏后仍在系统里跑 |
| WebView | 需要处理（构建/验证） | **无任何 WebView 代码**（`git grep -i webview` 零匹配） |

- 它只复刻了「应用隐藏大师」的**名字和伪装外观**（计算器伪装、隐藏空间、锁），没有虚拟化内核、没有包代理/身份模型/路径系统，**没有可借的 WebView 支持方案**。
- 顺带区分三条「隐藏」路线：`leodas66/AppHider` = root `pm uninstall -k --user 0`（真隐藏、需 root，app 不能运行）；`installcoco/AppHider` = DevicePolicyManager.setApplicationHidden（需 DO/PO）；Gaia/我们 = 虚拟化容器（查询层伪装 + guest 在容器进程内运行）。

## 四、结论

- 不引入；不从中借鉴 WebView 方案（它没有）。真正的 WebView 兼容问题只属于虚拟化容器路线（Gaia / 我们），我们的方案仍按之前结论：**ClassLoader 判据**（StackWalker 比对 WebView PathClassLoader）+ 紧邻 `BuildInfo` 帧兜底（+ 可选 ContextUtils 身份 Context）。
