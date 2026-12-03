plugins {
    id("java-gradle-plugin")
    id("maven-publish")
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}
val groupId = project.properties["GROUP_ID"] as String
var artifacts = project.properties["ARTIFACTS"] as String
var pluginVersion = project.properties["VERSION"] as String
//指定插件 ID 和入口
gradlePlugin {
    plugins {
        create("LogFilter") {
            id = "$groupId.$artifacts"
            group = groupId
            version = pluginVersion
            implementationClass = "com.vimedia.plugin.log.LogWhitelistPlugin"
        }
    }
}


//插件发布
publishing {
    repositories {
        maven {
            isAllowInsecureProtocol = true
            credentials {
                username = "lifeng"
                password = "lifeng0417"
            }
            url = uri("http://dnsdk.vimedia.cn:8081/repository/vimedia-plugin")
        }
    }
}
