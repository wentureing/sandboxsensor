# ApkSigningBlock.kt

## 职责

- 负责：从 APK 的 **APK Signing Block（v2 / v3）** 读取签名证书 DER（`certificates(file)`），供 `PackageInfoFactory.fillLegacySignatures` 在 `getPackageArchiveInfo` 拿不到签名时兜底；不依赖 `PackageManager`。
- 不负责：v1（META-INF/*.RSA）签名、APK 其他信息解析、证书校验（只按结构取 DER 字节）。

## 函数

| 签名 | 作用 | 副作用 / 前提 |
| --- | --- | --- |
| `certificates(file: File): List<ByteArray>` | 随机读文件尾（EOCD）→ APK Signing Block（magic `APK Sig Block 42`）→ v2(`0x7109871a`)/v3(`0xf05368c0`) → signer 的 `signed data` → `certificates` → DER 列表 | 只读；任何异常/结构不符返回**空列表**（不抛）；`MAX_BLOCK_SIZE=4MiB` |
| `findEocd` / `parseBlock` / `parseSigners` / `readSignerCerts` / `readU32` / `readU64`（private） | EOCD 定位、pair 遍历、length-prefixed 解包 | 全部做边界检查 |

## 偏差登记

| 偏差 | 原因 | 类型 | 观测 |
| --- | --- | --- | --- |
| 新文件（2026-12-16） | `fillLegacySignatures` 依赖 `context.packageManager.getPackageArchiveInfo(apkPath, GET_SIGNATURES)`，容器内返回 null（探针 `sign.sha1=(none)`，`[PMProxy] fillLegacySignatures: archive/signatures null`） | 修复（对 true 行为） | `ApkSigningBlockTest`（v2 合成 APK 解析出证书；无签名块/缺文件 → 空）；真机探针 `OAID sign.sha1` 应非 `(none)` |
| 只解析 v2/v3，不解析 v1（META-INF/*.RSA） | 探针 APK（`probe-e5f7480.apk`）只有 `APK Sig Block 42`、无 META-INF 签名（minSdk 30 / targetSdk 35 的现代构建）；v2/v3 覆盖容器内 APK | 中性 / 已知边界 | APK 无 v2/v3 时返回空列表 |

## 约束与坑

- 只读 file 的末尾 64 KiB（EOCD）与 signing block 本体（按 footer 的 size 精确读），不会读整包（deepseek APK 22MB 也只读几十 KB）。
- 拿到的证书 DER 直接包成 `android.content.pm.Signature(der)`；`PackageInfo.signatures` 的 SHA-1 与真机证书一致（同一张证书）。
- 纯 JVM 可测（无 android 依赖）；测试用合成 APK 字节（`buildApkWithV2`）。
