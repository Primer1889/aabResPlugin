import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.1.20"
    `java-gradle-plugin`
    signing
    id("com.vanniktech.maven.publish") version "0.34.0"
}

group = "io.github.primer1889"
version = "1.0.4"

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

    implementation("com.android.tools.build:aapt2-proto:8.7.2-12006047")
    implementation("com.google.protobuf:protobuf-java:3.25.5")

    implementation("com.android.tools.build:apksig:8.7.2")

    implementation(kotlin("stdlib"))

    testImplementation("junit:junit:4.13.2")
    testImplementation(gradleApi())
}

gradlePlugin {
    plugins {
        register("resGuardPlugin") {
            id = "io.github.primer1889"
            implementationClass = "com.aabres.resguard.ResGuardPlugin"
            displayName = "Android Res Guard Plugin"
            description = "Android Gradle 资源混淆打包插件，支持 AGP 7+/8+ 的 APK 与 AAB 构建产物混淆。"
        }
    }
}

// ---- Maven Central：通过 Central Portal API 上传（com.vanniktech.maven.publish）----
// 见 https://github.com/vanniktech/gradle-maven-publish-plugin/blob/main/docs/central.md
val pomName = "Android Res Guard Plugin"
val pomDescription =
    "Android Gradle 资源混淆打包插件，兼容 AGP 7+/8+，支持 APK 与 AAB 产物的资源路径混淆。"
val pomUrl = "https://github.com/Primer1889/aabResPlugin"
val pomScmUrl = "https://github.com/Primer1889/aabResPlugin"

mavenPublishing {
    publishToMavenCentral(automaticRelease = false)
    signAllPublications()
}

signing {
    useGpgCmd()
}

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

publishing {
    repositories {
        maven {
            name = "local"
            url = uri(rootProject.layout.buildDirectory.dir("repo"))
        }
    }
}
