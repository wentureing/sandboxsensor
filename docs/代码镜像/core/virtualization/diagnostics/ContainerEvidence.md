# ContainerEvidence.kt —— 容器侧证据快照

> 代码：`core/virtualization/src/main/java/com/nextvm/core/virtualization/diagnostics/ContainerEvidence.kt`
> 新增：2026-12-04（设计见 `设计-探针证据与容器证据交叉验证.md`）
> 调用：`VirtualApplicationManager` 的两条 bind 路径，**bind 完成后各写一次**

## 职责

在 guest 进程里写一份 **`container-evidence-<pid>.json`**，记录"容器做了什么"：

- **guest 身份**：`packageName` / `instanceId` / `slot`（从进程名 `pkg:pN` 解析）/ `processName` / `filesDir`
- **开关快照**：9 个 `debug.nextvm.*` 的原始字符串值（空串 = 未设置）
- **native 计数**：`hook stats` 原文 + 解析出的 10 个数字字段
- **证据清单**：本次进程相关的文件（名/大小/mtime/是否本 pid）

**不负责**：
- 判定"容器有没有骗过去" —— 那是 `tools/probe/reconcile.mjs` 三方对账的职责
- 复制其他日志的内容（见「偏差登记 #2」）
- 高频更新（**一次写全**，见「约束 #1」）

## 函数

| 函数 | 签名 | 说明 |
| --- | --- | --- |
| `writeOnce` | `fun writeOnce(filesDir: File, packageName: String, instanceId: String, nativeHookStats: String)` | 唯一公开入口。写 `<filesDir>/container-evidence-<pid>.json`；**失败不抛** |
| `currentSlot` | `private fun currentSlot(): Int` | 从 `Application.getProcessName()` 的 `:pN` 后缀解析；失败返回 `-1` |
| `parseIntField` | `private fun parseIntField(stats: String, key: String): Int` | 从 `key=value` 空格分隔的 `hook stats` 提取数字；缺省 `-1` |
| `listEvidence` | `private fun listEvidence(dir: File, pid: Int): JSONArray` | 列目录下的文件清单（**只列不复制**） |

## 输出结构

```json
{
  "schema": 1, "pid": 12345, "uptimeMs": 3063779047, "wallMs": 1796381508002,
  "guest": { "packageName": "...", "instanceId": "...", "slot": 0,
             "processName": "mark.via:p0", "filesDir": "..." },
  "flags": { "javaIo": "", "javaIoTranslate": "", "libAllow": "", "symAllow": "",
             "pkgAllow": "", "openDiag": "", "loadMonitor": "", "secNeoProbe": "", "verbose": "" },
  "native": { "raw": "libs=… applied=3 slots=29 …", "applied": 3, "slots": 29,
              "late_passes": 19, "sync_patch": 10, "sync_slow": 0, "sync_locked": 0,
              "sync_nf": 9, "sync_nf_dex": 3, "patch_req": 0, "patch_pass": 0 },
  "evidence": [ { "name": "breadcrumb-12345.log", "bytes": 8123,
                  "mtimeMs": 1796381508002, "thisPid": true }, … ]
}
```

## 偏差登记

| # | 偏差 | 类型 | 说明 |
| --- | --- | --- | --- |
| 1 | **`slot` 从进程名解析**，不是查 `VirtualProcessManager` | **必要（当前妥协）** | VAM 没注入 `VirtualProcessManager`（只有 `resourceManager`/`sandboxManager`）。解析进程名 `pkg:pN` 是零依赖做法；将来 VAM 注入后可改成 `getSlotForInstance(instanceId)`（更准确） |
| 2 | **只列文件清单，不复制内容** | **必要** | `breadcrumb` / `debug-trace` 是 append-only 高频日志，复制进来会引入锁且体积失控（实测 441KB/27 文件）。清单让外部脚本知道该拿哪些 |
| 3 | `native.raw` 与解析后的字段**并存** | 中性 | 解析失败时至少还有原文（`parseIntField` 缺省 `-1`，不会掩盖原文） |
| 4 | `flags` 用 `DebugFlags.str()` 读**原始字符串** | 中性 | `libAllow`/`symAllow`/`pkgAllow` 是逗号列表，不是布尔；`isOn` 会把它们当"非法值→default" |
| 5 | release 构建下 `flags` 全空 | 有意 | `DebugFlags.str()` 在非 debug 返回 `""`（`ENABLED=false`），与 `isOn` 一致 |

## 约束与坑

1. **一次写全（"少次多量"）**：只在 bind 完成后调用一次。**不要**做成"每次变化追加"——
   高频写盘会与 patch 线程抢 IO（这正是 `late_passes` 那类问题的来源）。
2. **两处调用点**：`bindViaFrameworkLoadedApk` 与 legacy 路径各一次。content 相同，
   但 `filesDir` 不同（两条路径拿到的 Application 实例不同）。
3. **写失败静默**：整个 `writeOnce` 包在一个 `try/catch(Throwable)` 里 —— 证据写不出来不能让 guest 起不来。
4. **`evidence[]` 不含快照自己**：`listEvidence` 在 `writeText` **之前**执行，
   所以清单里不会有 `container-evidence-<pid>.json`。这是刻意的 —— 否则快照会"列出自己"，
   内容与清单互相递归。
5. **`hook stats` 的字段是空格分隔的 `key=value`**，且顺序会随代码变化 —— 必须按 key 查找，不能按下标。
6. **`flags` 只有 9 个键**：新增开关要同步这张表（与探针 `Report.propsSnapshot` 的 9 个键保持一致）。
7. **探针侧对应物**：`Report.env(ctx)` 写的是"guest 视角"（`getPackageName`/`dataDir`），
   本文件写的是"容器视角"（`instanceId`/`slot`/patch 计数）。**两者不一致时才有信息量**。
