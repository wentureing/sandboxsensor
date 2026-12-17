# PeerProcessPolicy.kt

## 职责

- 负责（骨架，未接线）：收敛两处暴露面——同 uid 进程列表（`ENV peers` 里的 `com.nextvm.app` / 其它 guest）与诊断线程名（`RT threads` 的 `nextvm-diag`）。
- 不负责：进程生命周期（slot 租约）、诊断日志输出。

## 函数

| 签名 | 作用 | 状态 |
| --- | --- | --- |
| `filter(peers: List<String>, selfPackage: String): List<String>` | 过滤同 uid 进程列表 | **骨架**：原样返回 |
| `threadName(original: String): String` | 诊断线程名中性化 | **骨架**：原样返回 |

## 偏差登记

| 偏差 | 原因 | 类型 |
| --- | --- | --- |
| 骨架未接线（2026-12-17） | D7，先定接口 | 待办 |

## 约束与坑

- `peers` 来自 `ActivityManagerProxy.getRunningAppProcesses`（`handleGetRunningAppProcesses`）路径或 `/proc` 自读（探针 `ENV` 自己读 `/proc`）→ 探针读 `/proc` 时容器无法过滤（需另想：探针只看）；容器侧能改的是代理返回的列表。
- `nextvm-diag` 线程创建点需先定位（grep），改名影响诊断 tag（要同步）。
