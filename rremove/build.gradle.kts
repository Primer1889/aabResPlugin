import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.1.20"
    `java-gradle-plugin`
    signing
    id("com.vanniktech.maven.publish") version "0.34.0"
}

group = "io.github.primer1889"
version = "1.0.0.1"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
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

// ---- Maven Central：通过 Central Portal API 上传（com.vanniktech.maven.publish）----
val pomName = "rremove"
val pomDescription = "AGP 8+ 的 R 类瘦身插件。在 dex 之前删除配置名单里没有外部引用的 R 字段，并输出删除报告。"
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
