import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenLocal

plugins {
    `java-gradle-plugin`
    `maven-publish`
}

// 对外坐标固定为 com.github.Primer1889:logfilter:<tag>。
// group 写死，不用 -Pgroup，避免被改回 com.github.Primer1889.aabResPlugin。
// 版本仍用 -Pversion，也就是 git tag。默认版本只给本地发布用。
val publishedGroup = "com.github.Primer1889"
val publishedVersion = "1.0.4"

group = publishedGroup

val requestedVersion = providers.gradleProperty("version").orNull
version = if (requestedVersion.isNullOrBlank() || requestedVersion == "unspecified") {
    publishedVersion
} else {
    requestedVersion
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
}

gradlePlugin {
    plugins {
        register("logfilter") {
            id = "io.github.primer1889.logfilter"
            implementationClass = "com.vimedia.plugin.log.LogWhitelistPlugin"
            displayName = "Log Filter Plugin"
            description = "Gradle Settings 插件，构建时按前缀丢掉日志行。"
        }
    }
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        if (name != "pluginMaven") {
            return@configureEach
        }
        groupId = publishedGroup
        artifactId = "logfilter"
        pom {
            name.set("Log Filter Plugin")
            description.set("Gradle Settings 插件。构建时按前缀丢掉日志行，命令行和 Android Studio 的构建窗口都会生效。")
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

// 插件 marker 的 group 是插件 ID。JitPack 对外提供的是 com.github.Primer1889:logfilter。
tasks.withType<PublishToMavenLocal>().configureEach {
    if (name.contains("PluginMarker")) {
        enabled = false
    }
}
