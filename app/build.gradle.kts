plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("io.github.primer1889") version "1.0.0"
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
        // aab 混淆白名单
        "base/res/layout/mtrl_*",
        // 启动图标相关保留，避免桌面图标丢失
        "res/mipmap*/ic_launcher*",
        "res/drawable*/ic_launcher*",
        "base/res/mipmap*/ic_launcher*",
        "res/*/abc_*",
        "res/*/btn_*",
        "res/*/fragment_*",
        "res/*/mtrl_*",
        "res/*/m3_*",
        "res/*/material_*",
        "res/*/m3_*",
        "res/*/m3_*",
        "res/*/m3_*",
        "res/*/ic_*",
        "res/*/_*",
        "res/*/$*",
        "res/*/notification_",
    )
}

apply(from = "tools/aab-install.gradle.kts")
