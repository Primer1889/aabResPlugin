plugins {
    `java-gradle-plugin`
    signing
    id("com.vanniktech.maven.publish") version "0.34.0"
}

group = "io.github.primer1889"
version = "1.0.4"

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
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

// ---- Maven Central：通过 Central Portal API 上传（com.vanniktech.maven.publish）----
// 见 https://github.com/vanniktech/gradle-maven-publish-plugin/blob/main/docs/central.md
val pomName = "Log Filter Plugin"
val pomDescription =
    "Gradle Settings 插件。构建时按前缀丢掉日志行，命令行和 Android Studio 的构建窗口都会生效。"
val pomUrl = "https://github.com/Primer1889/aabResPlugin"
val pomScmUrl = "https://github.com/Primer1889/aabResPlugin"

mavenPublishing {
    publishToMavenCentral(automaticRelease = false)
    signAllPublications()

    pom {
        name.set(pomName)
        description.set(pomDescription)
        url.set(pomUrl)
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
            url.set(pomScmUrl)
        }
    }
}

signing {
    useGpgCmd()
}

publishing {
    repositories {
        maven {
            name = "local"
            url = uri(rootProject.layout.buildDirectory.dir("repo"))
        }
    }
}
