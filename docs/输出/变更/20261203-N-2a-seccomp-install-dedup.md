# 变更：N-2a seccomp 安装段收敛（2026-12-03）

## 目标

四个 `sc_install_filter_ex*`（v72 / v89 / v91 / v92）的**安装段逐行同构**（139 行 ×4 = 436 行），
抽成单一 `sc_install_prog()`，只保留版本标签差异。**指令数组一字不动**（零行为风险）。

## 影响范围

| 文件 | 改动 |
| --- | --- |
| `core/hook/src/main/cpp/native-hook.cpp` | 新增 `static long sc_install_prog(...)`（44 行）；四处安装段替换为一行调用（−127 行净变化） |

无新增文件、无 CMake 改动、无 JNI 契约改动。

## diff 预览（关键部分）

```diff
+// 安装已构造好的 seccomp 程序（四个 sc_install_filter_ex* 共用）。
+// ver 只用于日志区分版本：NULL/"" = 旧格式（v72），"v89"/"v91"/"v92" = 带版本标签。
+static long sc_install_prog(const struct sock_filter* f, size_t n,
+                            bool notif, bool tsync, const char* ver) {
+    char paren[16] = "";
+    char inline_sfx[16] = "";
+    if (ver != nullptr && ver[0] != '\0') {
+        snprintf(paren, sizeof(paren), " (%s)", ver);
+        snprintf(inline_sfx, sizeof(inline_sfx), "%s, ", ver);
+    }
+    struct sock_fprog prog;
+    prog.len = static_cast<unsigned short>(n);
+    prog.filter = const_cast<struct sock_filter*>(f);
+    prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
+    ...
+}
+
 long sc_install_filter_ex(bool notif, bool with_signals = true,
                           bool tsync = true) {
-    struct sock_fprog prog;
-    prog.len = static_cast<unsigned short>(sizeof(f) / sizeof(f[0]));
-    prog.filter = f;
-    prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
-    ...（36 行安装逻辑）
-    return -1;
+    return sc_install_prog(f, sizeof(f) / sizeof(f[0]), notif, tsync, nullptr);
 #endif
 }
```

v89/v91/v92 同理，末参分别为 `"v89"` / `"v91"` / `"v92"`。

## 等价性（逐条核对）

| 版本 | 原日志 | helper 生成 | 结果 |
| --- | --- | --- | --- |
| v72 | `USER_NOTIF filter installed, listener=` | `%s`+`""` | 同 |
| v89 | `USER_NOTIF filter installed (v89), listener=` | `%s`+`" (v89)"` | 同 |
| v72 | `filter installed (TSYNC)` | `(%sTSYNC)`+`""` | 同 |
| v89 | `filter installed (v89, TSYNC)` | `(%sTSYNC)`+`"v89, "` | 同 |
| v72 | `install FAILED (errno=` | `FAILED%s (errno=`+`""` | 同 |
| v89 | `install FAILED (v89) (errno=` | +`" (v89)"` | 同 |
| 全部 | `filter install FAILED (seccomp errno=%d, prctl errno=%d)` | 同上 | 同 |

`prog.len` 由 `sizeof(f)/sizeof(f[0])` 改为显式 `n`（调用点传同一表达式）；`prog.filter` 由 `f` 改为
`const_cast<>(f)`（原 `f` 非 const，等价）。

## 风险

| 风险 | 评估 / 处置 |
| --- | --- |
| 日志格式漂移（会被既有文档/判据引用） | 已逐条核对（上表），**无漂移** |
| `extern "C"` linkage（本批新增函数也在块内） | 参数/返回均为 C 兼容类型（`const struct sock_filter*`/`size_t`/`bool`/`const char*`），合法 |
| `static` 函数与既有 `sc_install_filter_ex` 同处块内 | 无冲突（不同名） |
| 指令数组 | **未改动**，行号与内容保持原样 |

## 回退

```powershell
git -C _ref/ShitJumpingVM revert <本批 sha>
```

或 `git checkout 0efa96c -- core/hook/src/main/cpp/native-hook.cpp` 恢复（该 sha 为上一轮编译失败的修复版，
不带本批改动）。

## 验证

| 层 | 判据 |
| --- | --- |
| 本地 | `paren-check` ✓（4452/1075/493）、`check-jni-contract` ✓（28/33）、`check-hook-tables` ✓ |
| CI | `container-build` success |
| 真机 | `suite=all` 106 项与 `probe-reports/c052fffb-clean` 逐项一致（ok=97/skip=7/fail=1 P28）；`H7.load_monitor=ok`、`applied=3 slots=29`、`applied=12`、`unrelocated=0`；零崩溃 |
| 日志 | `seccomp-diag: filter installed (v92, TSYNC)` 等行格式不变；`H7` 的 `verdict=both` 不变 |

## 不在本批（N-2a 第二段，评估后判定 ROI 偏低）

常量段抽取（`ScFilterNrs` + `sc_make_nrs`）**暂缓**，原因：

1. **四段常量并非完全相同** —— v92 的哨兵值用了不同基址：

   | 版本 | 信号类哨兵 | 路径类哨兵 |
   | --- | --- | --- |
   | v72 / v89 / v91 | `0x3FFFFF10` … `0x3FFFFF17` | `0x3FFFFF00` … `0x3FFFFF06` |
   | **v92** | `0x3FFFF2**1**0` … `0x3FFFF2**1**7` | `0x3FFFF2**0**0` … `0x3FFFF2**0**6` |

   两者都是"不可能命中的 nr"（aarch64 最大 syscall 号约 500），**语义等价且不可观测**，
   但代码里没有注释说明差异是有意还是笔误。要收敛必须把哨兵基址参数化。

2. **省不下行数**：公共常量 15 行 × 4 = 60 行，抽成 helper 后若**不动指令数组**，每个函数仍需
   15 行把结构体字段解构成原变量名（`const unsigned s_kill = K.s_kill;` …）⇒ 几乎不省；
   要真省只能把数组里 80 处标识符改成 `K.s_kill`，改动面大、收益约 60 行。

**结论**：本段的收益/风险比明显低于 N-2b（`sc_serve_notif` CCN 155 / 570 行），排在 N-2b 之后。
届时一并决定"统一哨兵（需登记为等价偏差）"还是"哨兵参数化（保留差异）"。

