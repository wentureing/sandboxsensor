// Gradle Kotlin DSL 里不能写 java.util.Properties / java.io.File ——
// `java` 会被优先解析成 Gradle 的 JavaPluginExtension（java { } 块），
// 于是 java.util 报 Unresolved reference: util（CI #22 已踩）。
// 必须在脚本顶部 import，或者用 alias 避开。
import java.io.File as JavaFile
import java.util.Properties as JavaProperties

plugins {
    id("com.android.application")
}

// ABI 由 -PprobeAbi= 指定；universal 表示不裁剪
val probeAbi: String = (providers.gradleProperty("probeAbi").orNull ?: "arm64-v8a").trim()

// ---- 签名凭据（与容器同一套 keystore，保证 adb install -r 可覆盖）----
// 参考 C:\Users\86177\Desktop\阅读器开发：显式 signingConfigs + 绝对路径，
// 不依赖 AGP 对 ~/.android/debug.keystore 的隐式推断（user.home 与 HOME 不一致时会静默新建）。
// 凭据优先级：CI 环境变量 > local.properties > 无（退回 AGP 默认 debug 签名）。
val signingProps = JavaProperties()
run {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { signingProps.load(it) }
    }
}
val ksStore: String? = System.getenv("STORE_FILE_NAME") ?: signingProps.getProperty("STORE_FILE_NAME")
val ksStorePwd: String? = System.getenv("KEYSTORE_PASSWORD") ?: signingProps.getProperty("KEYSTORE_PASSWORD")
val ksAlias: String? = System.getenv("STORE_ALIAS") ?: signingProps.getProperty("STORE_ALIAS")
val ksKeyPwd: String? = System.getenv("KEY_PASSWORD") ?: signingProps.getProperty("KEY_PASSWORD")
val hasFixedKeystore: Boolean =
    ksStore != null && JavaFile(ksStore).exists() && ksStorePwd != null
logger.lifecycle(
    "[signing] probe fixed keystore = " + (if (hasFixedKeystore) "$ksStore (exists)" else "NOT FOUND") +
        " | user.home=" + System.getProperty("user.home")
)

android {
    namespace = "com.sandbox.probe"
    compileSdk = 35
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "com.sandbox.probe"
        minSdk = 30
        targetSdk = 35
        // 2026-12-14：版本号不再写死 —— 此前恒为 23/1.22，装了新版也看不出来。
        // versionName 带 7 位 sha，versionCode 用 CI run 号（+100 保证大于旧值 23）。
        val probeSha = System.getenv("GITHUB_SHA")?.take(7) ?: "dev"
        val probeRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = probeRun?.plus(100) ?: 23
        versionName = "1.22-$probeSha"

        if (probeAbi != "universal") {
            ndk {
                abiFilters += probeAbi.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            }
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                cppFlags += "-std=c++17"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    /**
     * X3（跨 guest 调起 + 回调）需要两个**不同包名**的探针：
     * 容器按包名解析启动目标（`rewriteGuestStartIntent` → `virtualApps[pkg]`），
     * 同一个 APK 装两次包名相同 ⇒ 只能命中一个实例，无法构造跨实例调用。
     *
     * - `base` → `com.sandbox.probe`
     * - `p2`   → `com.sandbox.probe.p2`（`applicationIdSuffix = ".p2"`；`namespace` 不变，类名保持一致）
     *
     * **flavor 名不能叫 `main`**：Gradle 已有的 `main` sourceSet 会与它撞键
     * （实测 `Multiple entries with same key: main=[] and main=[]`，run #80 失败原因）。
     *
     * 构建：`:probe:assembleDebug` 出两个；产物 `*-base-debug.apk` / `*-p2-debug.apk`。
     */
    flavorDimensions += "variant"
    productFlavors {
        create("base") {
            dimension = "variant"
        }
        create("p2") {
            dimension = "variant"
            applicationIdSuffix = ".p2"
            versionNameSuffix = "-p2"
        }
    }

    // 显式签名：不依赖 AGP 对 ~/.android/debug.keystore 的隐式推断
    signingConfigs {
        if (hasFixedKeystore) {
            create("fixedDebug") {
                storeFile = file(ksStore!!)
                storePassword = ksStorePwd
                keyAlias = ksAlias ?: "androiddebugkey"
                keyPassword = ksKeyPwd ?: ksStorePwd
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            // 探针必须 debuggable，否则 run-as 不可用
            isDebuggable = true
            if (hasFixedKeystore) {
                signingConfig = signingConfigs.getByName("fixedDebug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Report.env() 用 BuildConfig.APPLICATION_ID 作"期望包名"（不依赖被测的 getPackageName）。
    // AGP 8 起 buildConfig 默认关闭，不开就 `cannot find symbol: BuildConfig`（2026-12-04 踩过）。
    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}
