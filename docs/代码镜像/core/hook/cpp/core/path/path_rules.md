# core/path/path_rules.cpp

## 职责
路径隐藏判定（is_path_hidden(rules, path)）—— 纯逻辑，入参传规则集合，不读全局。

## 函数
- ` ool nextvm::path::is_path_hidden(const std::unordered_set<std::string>& hidden, const std::string& path) `
- ` ool nextvm::path::... `（前缀/规则匹配，见源文件）

## 偏差登记
无（纯逻辑搬迁，N1 批）。

## 约束与坑
host 可测（cpp-core-test 的 path_rules_test + golden/path_vectors.tsv）；不得 include Android/JNI 头。
