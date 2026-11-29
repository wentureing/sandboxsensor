# 设计：白名单分级与 hook 生效矩阵（2026-11-29）

- 触发：两个疑问 —— ①"某种配置下 hook 是不是没全部生效（例如 via 在白名单）"；②"白名单也许要分级配置"。
- 结论先行：
  1. **白名单现有 5 个互相独立的维度**，任一维度都不代表"hook 全开"；**"via 在白名单"只影响 L1**，不影响 L5 的 patch 范围；
  2. **要"一档位一语义"，必须做分级配置**（4 档位）。

---

## 一、现有白名单/开关的 5 个独立维度（实测）

| # | 维度 | 位置 | 管什么 | 当前值（via） |
| --- | --- | --- | --- | --- |
| **1** | 豁免名单 | `path_spoof.conf` `[豁免名单]` | **L1**：不做路径形态欺骗（`pathFidelity=false`） | ✅ via 在内 |
| **2** | 欺骗名单 | `[欺骗名单]` | **L1**：允许合成路径 | ❌（`com.greenpoint...`） |
| **3** | 内容目录外部化名单 | `[内容目录外部化名单]` | **L1**：`getFilesDir()` 等返回 `vsandbox/<pkg>/…` | ✅ via 在内 |
| **4** | 各族开关 | `[各族开关]` | **规则表**：某族不产生合成路径（规则仍注册） | 全 `on` |
| **5** | 库级白名单 | `LibAllowDefaults.PKG_ALLOW / LIB_ALLOW / SYM_ALLOW` | **L5**：系统库是否 patch + patch 哪些符号 | **空**（G3 已回退） |

**加上运行期开关**：

| 开关 | 管什么 | 当前 |
| --- | --- | --- |
| `debug.nextvm.openDiag` | **L5 范围**：是"只 app 库"还是"全量系统库" | 关 |
| `debug.nextvm.javaIo` / `javaIoTranslate` | **L3**：Java 层是否安装/是否翻译 | 关 |
| `debug.nextvm.libcTrace` | 观测（非行为） | **开** |

---

## 二、实测生效矩阵（这是回答"hook 是否全生效"的关键）

| 配置组合 | L1（Context 路径） | L3（Java JNI） | L5（GOT patch） | via 的 `applied` | probe 的 `applied` |
| --- | --- | --- | --- | --- | --- |
| **默认（当前）**：via 在豁免+内容名单，`openDiag=0`，`javaIo=0` | **B 态生效**（返回 vsandbox） | ❌ 未安装 | **只 patch app 库** | **0**（via 无 native 库） | **1 / slots=12**（`libprobe.so`） |
| `openDiag=1` | 同上 | ❌ | **全量系统库** | 0（仍是 0，因无 native 库） | 50~81 |
| `javaIo=1`（只统计） | 同上 | ✅ 安装但不翻译 | 同上 | 0 | 12 + JNI 计数 |
| `javaIoTranslate=1` | 同上 | ✅ **翻译** | 同上 | 0 | 12 + 实际翻译 |

### 三个**容易误判**的点（都有实测）

| 误判 | 事实 |
| --- | --- |
| "via 在白名单 ⇒ hook 全开" | ❌ **via 在白名单只影响 L1**（路径 getter 返回什么）；L5 的 patch 范围由 `LibAllowDefaults`/`openDiag` 决定，与名单无关 |
| "`applied=0` ⇒ hook 坏了" | ❌ **via 是纯 Java（`so count=0`）** ⇒ 没有可 patch 的库 ⇒ `applied=0` 天然成立（详见 `结论-干净安装后离线保存异常的定位.md`） |
| "`libcTrace=1` 就能看到所有 open" | ❌ trace **有过滤条件**（caller 是 `libjavacore` 或路径含 `font/system/apex/vsandbox/external_*`）⇒ 探针的 `/data/data/com.sandbox.probe/…` 被滤掉，**不能拿"trace 无记录"当"hook 没生效"的证据** |

---

## 三、遗留问题（本轮未解决的，需下一轮）

**探针 `N03–N09` 全红**（`ok=94 / fail=9`）：

| 已确认 | 值 |
| --- | --- |
| `libprobe.so` 的 PLT 有 `open`/`openat`/`stat`/`access`/`fopen` | ✅（173 符号里都有） |
| 该库被 patch | ✅ `applied=1 slots=12` |
| 规则已同步到 native | ✅ `Path redirect: /data/data/com.sandbox.probe/ -> <sandbox>/` |
| 目标父目录存在 | ✅ `<instance>/files/` 有 breadcrumb/checks 等 |
| **但 `native_probe.txt` 没生成** | ❌ 翻译后写入失败或未被 hook |
| `libcTrace` 无记录 | ⚠️ **不能作反证**（路径被过滤规则排除） |

⇒ **必须加一条诊断才能定论**：在 `patch_library_got` 里对 `libprobe.so` 打印"实际打上的符号名清单"，
再判断 `open` 是否真的在 12 个槽里。

**另一个已确认的缺口**：`__open_2` 在 `libprobe.so` 的 PLT 里，但**不在我们的 hook 表** ⇒
无论 `open` 是否打上，**fortify 变体调用一定会漏翻译**（这就是计划 B2/B4 的必要性）。

---

## 四、白名单分级设计（解决"5 个独立维度"的可用性问题）

### 4.1 问题

现在"给某个 app 配白名单"要同时改 **4 处配置 + 2 个运行期属性**，而且**语义不直观**：
把 via 加进 `[豁免名单]` 并不会让它获得"内容目录外部化"，加进"内容外部化"也不会打开 L5。

### 4.2 方案：把"档位"作为唯一入口（推荐）

```ini
[层级档位]
# 一个包一个档位；未列出的包 = bare
# 显式配置（其它 4 节）仍然生效，且优先级高于档位，便于临时覆盖
mark.via=content
com.example.isolate=isolate
```

| 档位 | 豁免 | 欺骗 | 内容外部化 | L1 模式 | L3 | L5 | 典型用途 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **`bare`** | 否 | 否 | 否 | `SANDBOX_REAL` | off | off | 默认（等价今天） |
| **`isolate`** | **是** | 否 | 否 | `SANDBOX_REAL` | off | off | 只隔离、不改路径（最保守） |
| **`content`** | **是** | 否 | **是** | `EXTERNAL_VISIBLE` | off | **on（白名单库）** | 需要 WebView 读本地文件的 app（**via**） |
| **`full`** | 否 | **是** | 否 | `SYNTHETIC` | **on** | **on** | 反双开 + 真机形状（最激进） |

**关键收益**：`content` 档位**自动带上 L5 的白名单库 patch**（今天要单独配 `LibAllowDefaults`）⇒
"一档位 = 一个完整语义"，不再需要用户理解 5 个维度。

### 4.3 与现有配置的关系（兼容）

- `[层级档位]` 只是**快捷方式**：`load()` 时展开成对应的 4 节 + `LibAllow` 覆写；
- 现有 4 节仍然生效，**优先级：显式节 > 档位 > 内置默认**；
- 未配置 `[层级档位]` 的设备行为**完全不变**（零迁移）。

### 4.4 实施代价

| 项 | 内容 | 量 |
| --- | --- | --- |
| `PathSpoofConfig` | 新增 `[层级档位]` 解析 + `tierOf(pkg)` + 展开逻辑 | ~60 行 |
| `LibAllowDefaults` | 从常量改成"按 pkg 查询档位" | ~30 行 |
| `VirtualContext` | `contentRootMode` 从档位读取 | ~10 行 |
| CmdReceiver | `TIER_SET --es pkg X --es tier content` | ~25 行 |
| 测试 | `PathSpoofConfigTierTest`：每档位展开结果逐一断言 | ~80 行 |
| 文档 | 本文件 + 配置模板注释 | — |

**总计约 1 人日**，且能显著降低"配错了但看起来配了"的风险。

---

## 五、回答两个原始疑问（一句话版）

| 疑问 | 答案 |
| --- | --- |
| **某种配置下 hook 没全部生效？** | **是，而且这是常态**：默认配置下 **L3 完全未安装、L5 只 patch app 库**；只有 `openDiag=1`/`javaIo=1` 才会扩到系统库/Java 层。而 **"via 在白名单"只影响 L1，不改变 L3/L5 范围** |
| **白名单要分级配置？** | **需要**。现有 5 个独立维度无法表达"我要这个 app 完整支持内容目录"；建议加 `[层级档位]`（`bare/isolate/content/full`），一档位对应一组完整语义 |
