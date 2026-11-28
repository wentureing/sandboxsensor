# AppRedirections

## 职责

- **负责**：把"某个 guest 的路径重定向规则"**纯数据化**地构造出来（`List<Pair<from, to>>`），不碰 JNI、不碰全局状态。
- **不负责**：注册规则（`NativeHookBridge.addPathRedirection`）、建目录、发日志、判断白名单（调用方传 `externalDataRoot`）。

## 函数

| 签名 | 作用 | 前提/副作用 |
| --- | --- | --- |
| `build(guestPackageName, sandboxDataDir, externalDataRoot: String?): List<Pair<String,String>>` | 生成该 guest 的全部 app 级重定向规则 | 纯函数；`externalDataRoot == null` ⇒ 规则与"无 B 态"逐条相同 |

**`externalDataRoot` 语义**：非 null 时，`Android/data/<guest>/` 族（含宿主包名兜底）指向它；
OBB / media / 内部数据目录**永远**指向沙箱，不受影响。

## 偏差登记

| 偏差 | 内容 | 类型 | 为什么 | 如何观测 |
| --- | --- | --- | --- | --- |
| B 态外部族指向 vsandbox | `Android/data/<guest>/` → `/storage/emulated/0/vsandbox/<pkg>/external_data/` | **必要** | 让 `file://` 里不含宿主包名（WebView MIME）+ 路径真实可读；见 `docs/设计/设计-内容目录三态与真假取舍.md` | `debug-trace.log` 的 `Path redirect:` 行 |
| 宿主包名兜底 | `Android/data/com.nextvm.app/` → 同一 `extData` | **必要** | `getOpPackageName()` 返回宿主包名（AppOps 校验要求）；guest 自拼路径必须落回 guest 自己的目录，否则"保存到 A 从 B 读" | 同上 |
| OBB / media 不参与 B 态 | 永远指向 `<sandbox>/sdcard/Android/{obb,media}/<pkg>` | 中性 | 这两族 guest 很少用，先不动，减少影响面 | `AppRedirectionsTest.obb 与 media 不受白名单影响` |

## 约束与坑

1. **规则顺序无关紧要，长度有关**：native 侧 `path::redirect_path` 是**最长前缀优先**（`core/path_rules.cpp`），所以这里不需要"先注册长的"。
2. **带斜杠与不带斜杠是两条规则**：`getExternalFilesDir`/`getObbDir` 返回的前缀**恰好等于**前缀本身时，
   带斜杠的 `startsWith` 不成立 ⇒ 必须同时注册无斜杠变体（历史上踩过）。
3. **`externalDataRoot == null` 必须与历史规则**逐条**一致**：这是"白名单隔离"契约，
   由 `AppRedirectionsTest.非白名单时规则数与基线一致且不含 vsandbox` + `白名单只改外部族_其余逐条与基线相同` 固定。
4. **同构是前提**：`vsandbox/<pkg>/external_data/` 对应真机 `Android/data/<pkg>/`，
   其下 `files/<type>`、`cache/` 与真机一一对应 ⇒ 前缀替换天然对齐，**不需要任何"剥离/补齐"的特殊规则**。
   （2026-11-28 之前的布局是 `external_files/<type>`，省掉了 `files` 段，导致 guest 自拼路径多一层；现已改为同构。）
