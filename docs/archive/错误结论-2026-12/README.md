# 错误结论归档（2026-12）

> **这里的文档不是"没用了"，而是「结论已被实测推翻」。**
> 保留它们是为了：① 记住错在哪，避免重犯；② 保留当时的证据与推理过程。
> **不要拿这里的任何结论当依据**；每条都标明了"被什么推翻"和"现在的正确结论在哪"。

---

## 一、归档清单

| 文档 | 原结论 | 被什么推翻 | 现在看哪里 |
| --- | --- | --- | --- |
| **`调查-G3导致via崩溃.md`** | 「`libAllow=libjavacore` 会让 via 在 `onPostResume` 崩 `fontDirectory == null`，因此 `LibAllowDefaults` 必须保持全空」 | **2026-12-03 用户实测**：当前版本容器在 `libAllow=libjavacore` + 8 个符号下连续多轮 `suite=all`，via 启动与打开网页**均正常**，无 `fontDirectory` 崩溃 | `core/hook/.../LibAllowDefaults.kt`（默认已启用 `libjavacore`）；`docs/输出/记录/记录-20261203-干净安装J26失败交叉测试.md` §五 |
