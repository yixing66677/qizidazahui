plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.xiangqi"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.xiangqi"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 皮卡鱼引擎只提供 arm64-v8a 二进制，故只适配 64 位 ARM 架构
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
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