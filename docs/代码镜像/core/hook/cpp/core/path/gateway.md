# core/path/gateway.cpp（PathGateway 骨架，2026-12-15）

## 职责
路径系统的统一决策入口（PASS / MAP / DENY / EMULATE）：词法规范化 → terminal 根 → hidden 子树 → 最长前缀匹配 → 目标合法性。设计见 docs/设计/设计-多级路径翻译无冲突-20261215.md §六。

## 函数
- ` std::string normalize_lexical(const std::string&) `：折叠 ./..、合并多余斜杠、去尾斜杠（已实现）
- ` Decision resolve(path, rules, hidden, terminal_roots) `：骨架（当前只 normalize + 返回 PASS，reason=skeleton）；TODO 见源码注释

## 偏差登记
- 骨架阶段：**未接入任何 hook**（行为零变化）；返回 PASS + 规范化路径。

## 约束与坑
- 纯逻辑：不得 include JNI/Android/sys 头（host 可测）；旧实现 hooks/* / javaio / edirect_path 暂不动，按迁移顺序逐步切换。

