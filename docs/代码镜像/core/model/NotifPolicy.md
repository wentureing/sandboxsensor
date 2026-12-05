# NotifPolicy

> 代码：`core/model/src/main/java/com/nextvm/core/model/NotifPolicy.kt`
> 创建：2026-12-05
> 设计：`docs/设计/设计-系统服务代理的欺骗策略.md` §1

## 职责

**只回答一个问题：某个 guest 在某个系统服务上，应该"转发给系统"还是"本地拒绝"。**

- 负责：解析 `service_policy.conf` 的三级配置（全局 / 配置组 / 应用单独）、按优先级给出
  `(mode, source)`、支持运行时改（`CmdReceiver`）、持久化回文件。
- **不负责**：决定"拒绝时返回什么值"（那是 `SystemServiceProxyManager.proxyDefaultFor` 的事）、
  代理的安装与拦截、`forward` 模式下包名改写与 `PendingIntent` 处理。

## 函数

| 签名 | 作用 | 关键副作用 / 前提 |
| --- | --- | --- |
| `load(dir: File)` | 读配置；文件不存在则生成模板 | **只在启动时调一次**（`NextVmApplication.onCreate`）；改配置需重启 guest；读失败保持空集合 = 全用内置默认 |
| `modeOf(pkg, service): String` | 取生效模式字符串 | 纯查询 |
| `modeWithSource(pkg, service): Pair<String, String>` | 同 `modeOf` + **来源** | `source` ∈ `app` / `group:<名>` / `global` / `builtin`；**排查"改了没生效"必须看它** |
| `shouldForward(pkg, service): Boolean` | `mode == forward` 的快捷判断 | 代理侧调用 |
| `setPerApp(pkg, service, mode)` | 写应用单独层 | 立即 `persist()`；非法 mode 返回 `false` |
| `clearPerApp(pkg, service)` | 删应用单独层 | 回落到组/全局 |
| `setGlobal(service, mode)` | 写全局层 | 同上 |
| `setGroup(name, service, mode, packages?)` | 写组层 | `packages != null` 时**替换**该组的包列表 |
| `snapshot(): String` | 只读快照（`POLICY_LIST` 用） | 显式配置与 `builtin:` 分开显示 |
| `persist()` | 内存态写回文件 | 写失败不影响内存态；下次启动回落旧值 |
| `isLoaded(): Boolean` | 是否已 load | — |

## 偏差登记

| 偏差 | 内容 | 类型 | 观测 |
| --- | --- | --- | --- |
| **不实时生效** | 与 `PathSpoofConfig` 一致：`load()` 只在启动时调一次 | **必要偏差**（避免每帧读文件） | `POLICY_SET` 的日志带「重启 guest 后生效」 |
| **三种模式只实现 two** | 设计文档里的 `internal`（容器内通知）**未实现**（用户 2026-12-05：作为计划暂不实现） | **待实现**（不是偏差） | `isKnownMode` 只认 `forward`/`block`；配置写 `internal` 会被忽略 |
| **方法名前缀判 true/false** | `proxyDefaultFor` 用 `set*`/`add*`/`send*` 等前缀判断"登记类 → true"，其余 → false | **必要偏差**（外层兜底时拿不到语义） | 误判时看 `SvcTrace` 的 `proxy.default(...)` 行 |
| **组名/包名不校验存在性** | 配置里写了不存在的包名也接受 | 中性偏差 | `snapshot()` 会列出，人工核对 |

## 约束与坑

- **三级优先级固定**：`perApp > group > global > builtin`。`modeWithSource` 的实现顺序就是这个顺序，
  改顺序会静默改变所有 guest 的行为。
- **`user 可见的默认值**由 `builtinDefault()` 决定：
  通知 `forward`、无障碍/壁纸/DevicePolicy `block`、媒体 `forward`。
  **改这里等于改所有未配置 guest 的行为**，必须同时更新设计文档。
- **`[组-<名>]` 的 `packages = a, b, c` 会整段替换**，不是追加 —— 要追加得先读 `snapshot()`。
- **配置文件里的 mode 一律小写化**（`load()` 里 `toLowerCase()`），所以写 `Forward` 也认；
  但 `setPerApp` 等运行时 API **不做小写化**，传大写会因 `isKnownMode` 失败而返回 `false`。
- **`load()` 会清空全部内存态**，所以在 `persist()` 之前调用 `load()` 会丢掉未落盘的修改。
- **代理侧只在"通知"接了这一层**（`handleEnqueueNotification`）。
  无障碍/壁纸/DP/媒体的"内部拒绝"是**硬编码在各自代理里**的（不查配置），
  因为它们没有"用户可能想开"的场景。若将来要可配，需要在各自代理里加同样的 `NotifPolicy` 判断。
