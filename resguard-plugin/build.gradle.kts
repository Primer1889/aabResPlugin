import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.1.20"
    `java-gradle-plugin`
    `maven-publish`
}

group = "com.aabres"
version = "1.0.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // 与 Gradle 8.11.1 内嵌 Kotlin 保持兼容
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    // 同时兼容 AGP 7+ 和 AGP 8+（二进制 API 来自 gradle-api）
    compileOnly("com.android.tools.build:gradle:8.7.2")
    compileOnly("com.android.tools.build:gradle-api:8.7.2")

    // AAB 资源索引表 resources.pb 的 protobuf 定义（com.android.aapt.Resources）
    // 用于同步改写 FileReference.path，避免 bundletool 的 ResourceTableValidator 校验失败
    implementation("com.android.tools.build:aapt2-proto:8.7.2-12006047")
    // aapt2-proto 把 protobuf-java 声明成 runtime scope，这里必须显式加到编译 classpath；
    // 并且锁死 3.x——protobuf-java 4.x 已移除 GeneratedMessageV3，而 aapt2 生成的类仍继承该基类。
    implementation("com.google.protobuf:protobuf-java:3.25.5")

    implementation(kotlin("stdlib"))

    testImplementation("junit:junit:4.13.2")
}

gradlePlugin {
    plugins {
        register("resGuardPlugin") {
            id = "com.aabres.resguard"
            implementationClass = "com.aabres.resguard.ResGuardPlugin"
            displayName = "Android Res Guard Plugin"
            description = "Android Gradle 资源混淆打包插件，支持 AGP 7+/8+ 的 APK 与 AAB 构建产物混淆。"
        }
    }
}

publishing {
    repositories {
        maven {
            name = "local"
            url = uri(rootProject.layout.buildDirectory.dir("repo"))
        }
    }
}
