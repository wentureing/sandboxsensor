# core/path/diag_path.cpp

## 职责
诊断路径三态分类：`kNone` / `kCountOnly`（诊断文件）/ `kNoTranslate`（诊断目录前缀）—— 决定"哪条路径永不翻译"。

## 函数
- ` int parse_roots(const char* csv, char* arena, size_t arenaSize, Roots* out) `
- ` DiagPathKind classify(const char* path, const Roots* roots, const char* const* markers, int markerCount) `
- ` const char* kind_name(DiagPathKind k) `

## 偏差登记
无。语义决定隔离是否失效（误判会把 guest 数据豁免），用 golden 向量固定。

## 约束与坑
口径：空串→kNone；前缀命中 roots→kNoTranslate（最高优先）；文件名命中 markers→kCountOnly。
host 可测：diag_path_test + golden/diag_path_vectors.tsv。
