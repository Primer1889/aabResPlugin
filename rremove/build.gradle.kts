import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenLocal
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.1.20"
    `java-gradle-plugin`
    `maven-publish`
}

// JitPack 把 com.github.Primer1889:rremove 当成仓库 Primer1889/rremove，访问会 401。
// 一次构建只有一个 com.github 产物时，又会被改写成 com.github.Primer1889:aabResPlugin。
// 同时发布 rremove 和 rremove-marker，JitPack 才按多模块保留 artifactId。
// 对外坐标：com.github.Primer1889.aabResPlugin:rremove:<tag>。版本用 -Pversion，也就是 git tag。
val publishedGroup = "com.github.Primer1889.aabResPlugin"
val publishedVersion = "1.0.7"

group = publishedGroup

val requestedVersion = providers.gradleProperty("version").orNull
version = if (requestedVersion.isNullOrBlank() || requestedVersion == "unspecified") {
    publishedVersion
} else {
    requestedVersion
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    compileOnly("com.android.tools.build:gradle:8.7.2")
    compileOnly("com.android.tools.build:gradle-api:8.7.2")

    implementation("org.ow2.asm:asm:9.7.1")
    implementation("org.ow2.asm:asm-tree:9.7.1")
    implementation(kotlin("stdlib"))

    testImplementation("junit:junit:4.13.2")
    testImplementation(gradleApi())
}

gradlePlugin {
    plugins {
        register("rremove") {
            id = "io.github.primer1889.rremove"
            implementationClass = "com.aabres.rremove.RRemovePlugin"
            displayName = "rremove"
            description = "AGP 8+ 的 R 类瘦身插件。dex 之前删除配置名单里没有外部引用的 R 字段。"
        }
    }
}

val coordinateMarkerJar = tasks.register<org.gradle.api.tasks.bundling.Jar>("coordinateMarkerJar") {
    archiveBaseName.set("rremove-marker")
}

publishing {
    publications {
        create<MavenPublication>("coordinateMarker") {
            groupId = publishedGroup
            artifactId = "rremove-marker"
            artifact(coordinateMarkerJar)
            pom {
                name.set("rremove-marker")
                description.set("让 JitPack 按多模块发布 rremove，这个坐标本身不用依赖。")
            }
        }
    }
    publications.withType<MavenPublication>().configureEach {
        if (name != "pluginMaven") {
            return@configureEach
        }
        groupId = publishedGroup
        artifactId = "rremove"
        pom {
            name.set("rremove")
            description.set("AGP 8+ 的 R 类瘦身插件。在 dex 之前删除配置名单里没有外部引用的 R 字段，并输出删除报告。")
            url.set("https://github.com/Primer1889/aabResPlugin")
            licenses {
                license {
                    name.set("The Apache License, Version 2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                }
            }
            developers {
                developer {
                    id.set("aabres")
                    name.set("aabres")
                }
            }
            scm {
                connection.set("scm:git:git://github.com/Primer1889/aabResPlugin.git")
                developerConnection.set("scm:git:ssh://git@github.com/Primer1889/aabResPlugin.git")
                url.set("https://github.com/Primer1889/aabResPlugin")
            }
        }
    }
}

// 插件 marker 的 group 是插件 ID。JitPack 对外提供的是 com.github.Primer1889.aabResPlugin:rremove。
tasks.withType<PublishToMavenLocal>().configureEach {
    if (name.contains("PluginMarker")) {
        enabled = false
    }
}
