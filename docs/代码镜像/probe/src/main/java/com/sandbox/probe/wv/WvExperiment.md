# WvExperiment（探针 WebView 实验数据）

## 职责

承载**一个** WebView 实验的静态信息与结果（id / 标题 / 期望 / 实测）。
不负责执行、不碰 View、不做 I/O。

## 函数

| 签名 | 作用 |
| --- | --- |
| `WvExperiment(String id, String title, String expectation)` | 构造；`result` 初始为空串 |
| `withResult(String result)` | 写入实测结果并返回自身（便于链式） |
| `matched()` | 结果是否以期望字符串开头（给 UI 打 ✓/✗） |

## 偏差登记

无（纯数据类，不涉及 AOSP 行为）。

## 约束与坑

- `matched()` 是**前缀比对**，期望串必须写成"结果的前缀"（如 `"text/html"`），不是完整句。
- 空 `expectation` 时 `matched()` 恒 false —— 未定义期望的实验不要用它渲染 ✓。
