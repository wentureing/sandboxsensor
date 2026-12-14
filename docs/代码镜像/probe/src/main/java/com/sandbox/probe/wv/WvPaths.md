# WvPaths（探针 WebView 路径构造）

## 职责

**唯一**决定「WebView 实验测哪条路径」的地方。全部为纯函数（只依赖 `Context` 的
`getFilesDir()` / `getPackageName()`），便于把 E1 的"真实 / 合成"对照集中管理。

不负责：写文件、启 WebView、判断 MIME。

## 函数

| 签名 | 作用 |
| --- | --- |
| `sandbox(Context, String name)` | `getFilesDir()/name` —— **真实存在**（探针自己写在沙箱里） |
| `synthetic(Context, String name)` | `/data/user/0/<guestPkg>/files/<name>` —— 合成路径，真实 FS 通常**不存在** |
| `tmp(String name)` | `/data/local/tmp/<name>` —— 容器不该改写的路径（W14） |
| `sharedNoPkg(String name)` | `/storage/emulated/0/vsandbox/<name>` —— 共享存储、**不含包名**（W-e） |
| `externalPrivate(Context, String name)` | `/storage/emulated/0/Android/data/<宿主包名>/files/<name>` —— 外部私有（W-c） |

## 偏差登记

无。

## 约束与坑

- **必须通过这里的函数拿路径**，否则"测的是哪条路径"会散落在实验代码里，无法对照。
- `synthetic()` 用的是 `getPackageName()`（guest 视角）；在宿主侧跑时它等于探针自己的包名，
  在容器里跑时是 guest 包名 —— 这正是 E1 想要的"guest 看到但不存在"的形态。
- `sharedNoPkg()` 不加包名是**刻意的**：换到 `Android/data/<pkg>` 会被判为 app 私有区（W-c 实测 `text/plain`）。
