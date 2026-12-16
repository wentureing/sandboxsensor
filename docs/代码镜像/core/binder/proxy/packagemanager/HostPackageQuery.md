# HostPackageQuery.kt

## 职责

- 负责：通过 `PackageManagerProxy` 持有的**原始 IPackageManager**（动态代理包之前的 `original`）查询宿主真实包信息，绕开本进程内已安装的 PM 代理（避免递归与 guest 隐藏规则）。
- 不负责：可见性判定（`PackageVisibilityPolicy`）、白名单读写（`PackageConfigStore`）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `attach(original: Any)` | 登记原始 IPackageManager | 由 `PackageManagerProxy.init` 调用；每进程一份 |
| `applicationInfo(packageName: String): ApplicationInfo?` | 查宿主真实 ApplicationInfo | 反射调 `getApplicationInfo(String, long, int)`；任何异常返回 null |
| `installedApplicationPackages(): List<String>` | 宿主已安装应用包名快照（sorted） | 反射调 `getInstalledApplications(long, int)`；`ParceledListSlice` 取 `getList()`；失败返回空表 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 不用 `AppGlobals.getInitialApplication()`（原 S1–S3 实现） | `AppGlobals` 是 hidden API，SDK 编译不可见（`module-test` 报 Unresolved reference）；且 guest 进程里 `mInitialApplication` 已被替换为 guest Application | 必要偏差 | `package-config.json` 的 `hostPackages` 是否非空；跨包启动门拒绝日志 |
| 直接反射原始 IPackageManager，而不是 `context.packageManager` | 后者会再次进入 `PackageManagerProxy.invoke`，形成递归，并被 guest 隐藏规则挡掉 | 必要偏差 | — |

## 2026-12-17 增补（D1 已安装包列表）

- 新增 `installedPackages(flags)` / `installedApplications(flags)` / `invokeList(name, flags)`：一次反射取宿主全量（`getInstalledPackages`/`getInstalledApplications`，兼容 `(long,int)`/`(int,int)` 与 `ParceledListSlice.getList()`）；供 `PackageManagerProxy.handleGetInstalledPackages/Applications` 合并宿主快照可见包（`hostPackages` ∩ `isHostPackageVisible`，排除容器包）。

## 约束与坑

- 纯 JVM 不可测：依赖 `android.content.pm.ApplicationInfo` 与动态代理 `original`；因此没有 `*Test.kt`，验证走真机探针（W45）与 `module-test` 编译。
- 方法重载按「名字 + 参数个数 + 指定位置为 long」匹配（`getApplicationInfo` 3 参、`getInstalledApplications` 2 参）；AOSP 若改签名会静默返回 null/空表。
- `attach` 必须早于任何 `applicationInfo` 调用（`PackageManagerProxy` 构造即 attach）。
