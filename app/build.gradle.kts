import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// 本地签名配置（已被 .gitignore 排除，不随仓库提交）：
// 有它时 Debug 包也用同一把项目密钥签名，覆盖安装不会因签名不一致清空数据；没有它时退回系统默认 Debug 签名。
val localKeystorePropsFile = rootProject.file("keystore.properties")
val localKeystoreProps = Properties().apply {
    if (localKeystorePropsFile.exists()) {
        localKeystorePropsFile.inputStream().use { load(it) }
    }
}
val hasLocalKeystore = localKeystorePropsFile.exists()

android {
    namespace = "com.example.xiangqi"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.xiangqi"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "1.3.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ARM64 使用完整引擎；x86_64 只携带 Fairy-Stockfish（中国象棋/国际象棋/日本将棋/变体共用）
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (hasLocalKeystore) {
            create("localProjectKey") {
                storeFile = file(localKeystoreProps.getProperty("storeFile"))
                storePassword = localKeystoreProps.getProperty("storePassword")
                keyAlias = localKeystoreProps.getProperty("keyAlias")
                keyPassword = localKeystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (hasLocalKeystore) signingConfig = signingConfigs.getByName("localProjectKey")
        }
        release {
            // 本地存在 keystore.properties 时正式包自动用同一把项目密钥签名；没有配置时产出 unsigned 包，可再用 apksigner 手动签名。
            if (hasLocalKeystore) signingConfig = signingConfigs.getByName("localProjectKey")
            // R8 代码混淆/压缩 + 资源压缩 + 优化全部开启，保留规则见 src/main/keepRules
            isMinifyEnabled = true
            isShrinkResources = true
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // 引擎以原生库形式随包发布，必须解压为真实文件到 nativeLibraryDir 才能被 exec 执行，
    // 故开启 legacy 打包（等价于 android:extractNativeLibs=true）。
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    // Kotlin 协程：引擎通信、文件读写等耗时操作全部放到协程，禁止阻塞主线程
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}

// 测试包版本号固定显示 1.0，不受正式版 versionName 升级影响
androidComponents {
    onVariants { variant ->
        if (variant.buildType == "debug") {
            variant.outputs.forEach { output ->
                output.versionName.set("1.0")
            }
        }
    }
}