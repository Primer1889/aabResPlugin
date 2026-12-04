pluginManagement {
    repositories {
        // 示例工程用 includeBuild 引入插件。这里的仓库解析 AGP 等依赖。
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
    includeBuild("dependencies")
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
