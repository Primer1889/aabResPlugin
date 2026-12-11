import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenLocal

plugins {
    `java-gradle-plugin`
    `maven-publish`
}

// JitPack 把 com.github.Primer1889:logfilter 当成仓库 Primer1889/logfilter，访问会 401。
// 一次构建只有一个 com.github 产物时，又会被改写成 com.github.Primer1889:aabResPlugin。
// 同时发布 logfilter 和 logfilter-marker，JitPack 才按多模块保留 artifactId。
// 对外坐标：com.github.Primer1889.aabResPlugin:logfilter:<tag>。版本用 -Pversion，也就是 git tag。
val publishedGroup = "com.github.Primer1889.aabResPlugin"
val publishedVersion = "1.0.10"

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
    options.encoding = "UTF-8"
    options.release.set(8)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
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

val coordinateMarkerJar = tasks.register<org.gradle.api.tasks.bundling.Jar>("coordinateMarkerJar") {
    archiveBaseName.set("logfilter-marker")
}

publishing {
    publications {
        create<MavenPublication>("coordinateMarker") {
            groupId = publishedGroup
            artifactId = "logfilter-marker"
            artifact(coordinateMarkerJar)
            pom {
                name.set("logfilter-marker")
                description.set("让 JitPack 按多模块发布 logfilter，这个坐标本身不用依赖。")
            }
        }
    }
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

// 插件 marker 的 group 是插件 ID。JitPack 对外提供的是 com.github.Primer1889.aabResPlugin:logfilter。
tasks.withType<PublishToMavenLocal>().configureEach {
    if (name.contains("PluginMarker")) {
        enabled = false
    }
}
