plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
//    id("io.github.primer1889.resguard") version "resguard-1.0.13"
    // 与 settings.gradle.kts 中 includeBuild("resguard-plugin") 联调；发布版请改回 version "resguard-x.y.z"
    id("io.github.primer1889.resguard")
    id("io.github.primer1889.dependencies")
}

android {
    namespace = "com.example.aabresguard"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.aabresguard"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("tmp/sign/primer.keystore")
            storePassword = (project.findProperty("RELEASE_STORE_PASSWORD") as String?) ?: ""
            keyAlias = (project.findProperty("RELEASE_KEY_ALIAS") as String?) ?: "primer"
            keyPassword = (project.findProperty("RELEASE_KEY_PASSWORD") as String?) ?: ""
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    compileOnly("com.android.tools.build:aapt2-proto:8.7.2-12006047")
}

// 资源混淆插件 DSL 配置
resGuard {
    enable = true
    verbose = false
    whiteList = setOf(
        "AndroidManifest.xml",
        "resources.arsc",
        "resources.pb",
        "META-INF/**",
        "kotlin/**",
        "assets/**",
        "lib/**",
        // APK 与 AAB 共用：只写 res/ 规则即可（AAB 内 base/res/... 会自动按同一规则匹配）
        "res/layout/abc_*",
        "res/drawable/abc_*",
    )
}

// 依赖树里出现这些坐标时，从打包依赖中移除，不中断构建。
dependencyBan {

}

apply(from = "tools/aab-install.gradle.kts")
apply(from = "tools/aab-to-apk.gradle.kts")

// AAB 打包成功后把 bundle 转成 universal APK。转换过程在 tools/aab-to-apk.gradle.kts。
gradle.buildFinished {
    if (failure != null) return@buildFinished
    (extra["convertAabToApk"] as? Runnable)?.run()
}
