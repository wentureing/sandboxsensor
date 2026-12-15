# 架构：javaIo 的 AOSP 对照表（2026-12-15，唯一汇总表）

> 背景：io 相关 API 的「是否对照 AOSP」原先散落在各镜像文档/W41 记录里。本表是**唯一汇总入口**；
> 逐文件实现细节仍看 `docs/代码镜像/core/hook/cpp/javaio/*.md`。
> 对照源：`tools/tmp/libcore-src/ojluni/src/main/java/java/io/UnixFileSystem.java`（ojluni = AOSP libcore）、
> `tools/tmp/libcore-src/luni/src/main/java/libcore/io/Linux.java`。
> 通用约定：所有 hook 都走 `java_io_resolve`（翻译 + `translate` 开关）；失败抛 **`android/system/ErrnoException`**（旧版 fallback `libcore/io`），
> 不抛 `FileNotFoundException`；open/access 已加 EINTR 重试。

## 一、`libcore.io.Linux`（JNI 方法，逐个 `RegisterNatives`）

| 方法（AOSP 签名） | 我们的实现 | 对照 AOSP | 备注 |
| --- | --- | --- | --- |
| `open(String,int,int) → FileDescriptor` | ✅ `hooked_java_linux_open` | ✅ 语义对齐（v148） | 失败抛 ErrnoException；null path → NPE |
| `access(String,int) → boolean` | ✅ `hooked_java_linux_access` | ✅ 语义对齐 | 失败**抛** ErrnoException（不是返回 false） |
| `mkdir(String,int) → void` | ✅ `hooked_java_linux_mkdir` | ✅ | 失败抛 ErrnoException |
| `unlink(String) → void` | ✅ `hooked_java_linux_unlink` | ✅ | |
| `remove(String) → void` | ✅ `hooked_java_linux_remove`（2026-12-15 补） | ✅ | **`File.delete()` 走的就是它**（AOSP 没有 `delete0`） |
| `rename(String,String) → void` | ✅ `hooked_java_linux_rename` | ✅ | |
| `stat/lstat(String) → StructStat` | ✅ `hooked_java_linux_stat/lstat` | ✅（StructStat 由 `java_io_make_struct_stat` 填） | |
| `fstat(FileDescriptor) → StructStat` | ✅ `hooked_java_linux_fstat` | ✅ | |
| `chmod(String,int) → void` | ✅ `hooked_java_linux_chmod`（2026-12-15 补） | ✅ | |
| `link(String,String) → void` | ✅ `hooked_java_linux_link`（2026-12-15 补） | ✅ 实现对齐；**平台仍返 EACCES**：W42 实测 `Os.link` 翻译后路径正确（debug-trace #68 目标在沙箱内）但 `::link` 得 errno=13 → 系统/SELinux 对 app 硬链接的既有拒绝，不是容器缺陷 | via 启动日志里的 `link failed: EACCES` 同源 |
| `symlink(String,String) → void` | ✅ `hooked_java_linux_symlink`（2026-12-15 补） | ✅ | |
| `readlink(String) → String` | ✅ `hooked_java_linux_readlink`（2026-12-15 补） | ⚠️ 语义对齐但**返回沙箱真实目标**（泄露面，待评估） | M12 旧账 |
| `openat` / `openat64` | ❌ 未 hook | — | 缺口（`openat` 有真实调用方时再补） |
| `faccessat` / `faccessat2` | ❌ | — | 缺口 |
| `fstatat` / `newfstatat` | ❌ | — | 缺口 |
| `mkdirat` / `unlinkat` / `renameat` | ❌ | — | 缺口（native 层已 hook） |
| `rmdir` / `truncate` / `ftruncate` | ❌ | — | 缺口 |
| `utimensat` / `fchmod` / `fchown` / `lchown` | ❌ | — | 缺口 |
| `statvfs` / `fstatvfs` | ❌ | — | 缺口 |
| `getxattr` / `setxattr` / `listxattr` / `removexattr` | ❌ | — | 缺口 |

## 二、`java.io.UnixFileSystem`（JNI 方法）

| 方法（AOSP 签名） | 我们的实现 | 对照 AOSP | 备注 |
| --- | --- | --- | --- |
| `canonicalize0(String) → String` | ✅ `hooked_ufs_canonicalize0` | ⚠️ **有意偏差**：翻译后的路径返回**逻辑规范化后的合成路径**（不返回沙箱真实路径） | 防泄露；见镜像文档 |
| `list0(File) → String[]` | ✅ `hooked_ufs_list0` | ✅（失败返 null） | |
| `createDirectory0(File) → boolean` | ✅ `hooked_ufs_createDirectory0` | ✅ | |
| `createFileExclusively0(String) → boolean` | ✅ `hooked_ufs_createFileExclusively0` | ✅ | |
| `getBooleanAttributes0(String) → int` | ✅ `hooked_ufs_getBooleanAttributes0` | ✅ | 不返回 BA_HIDDEN（AOSP 同） |
| `getLastModifiedTime0(File) → long` | ✅ `hooked_ufs_getLastModifiedTime0` | ✅ | |
| `setLastModifiedTime0(File,long) → boolean` | ✅ `hooked_ufs_setLastModifiedTime0` | ✅（utimes） | |
| `setReadOnly0(File) → boolean` | ✅ `hooked_ufs_setReadOnly0` | ✅（chmod 去写位） | |
| `setPermission0(File,int,boolean,boolean) → boolean` | ✅ `hooked_ufs_setPermission0`（2026-12-15） | ✅ 4 参签名与 AOSP 一致（`File;IZZ`） | W41 实测已通 |
| `getSpace0(File,int) → long` | ✅ `hooked_ufs_getSpace`（2026-12-15，**注册名 getSpace0**） | ✅（statvfs：kind 0/1/2 → blocks/bfree/bavail×frsize） | 旧版错注册成 `getSpace` → 不生效 |
| `delete0(File)` | — | AOSP **已移除**（`// private native boolean delete0`） | `File.delete()` 走 `Libcore.os.remove` → `Linux.remove`（已 hook） |
| `getNameMax0(String) → long` | ❌ 未 hook | — | 缺口（只用于路径长度上限探测，影响小） |

## 三、未覆盖的 Java 层族（记录在册，非本轮）
| 族 | 状态 |
| --- | --- |
| `sun.nio.fs.UnixNativeDispatcher`（NIO2 `Files/Paths`，38 个 native，全部 `long pathAddress`=NativeBuffer） | ❌ 未接入；2026-12-15 建**最小集骨架** `javaio/nio2_hooks.cpp`（open0/stat1/lstat0/mkdir0/unlink0/readlink0 全 //TODO，未注册 RegisterNatives） |
| `java.io.File` 的其它 native（rename0 已在 AOSP 移除走 `Linux.rename`，已覆盖） | — |

## 四、维护规则
1. **新增/修改任何 javaIo hook 时，必须同步更新本表**（一行：方法 / 实现 / 是否对照 AOSP / 备注）；
2. 「对照 AOSP」以本地 `tools/tmp/libcore-src` 对应源码为准；签名不一致必须在表里写「⚠️偏差」并说明；
3. 探针回归：`W41`（File/流/UFS/NIO2/RAF/FileChannel 逐项）+ `W41` 的 `delete`/`setWritable`/`getFreeSpace` 三项专盯本表新增项。
