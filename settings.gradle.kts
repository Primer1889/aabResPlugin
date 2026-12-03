pluginManagement {
    repositories {
        // 仅发布在 Maven Central 的插件（如 io.github.primer1889）必须先能解析到；勿把 gradlePluginPortal 放首位
        mavenCentral()
        gradlePluginPortal()
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
    }
    includeBuild("resguard-plugin") // 本地调试插件源码时取消本行注释
    includeBuild("logfilter")
    includeBuild("rremove")
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "aabResPlugin"

include(":app")
