# dependencies

扫描 Android 打包时的依赖树。解析结果里出现拦截列表中的库或版本时，从打包依赖中移除，不打进 APK / AAB，构建继续。

比较的是 **Gradle 解析之后真正选中的版本**。被冲突策略丢掉的旧版本不在树里，不会被移除。要去掉整个库，写 `group:name`。版本规则命中当前选中的版本时，这个库会整份从打包依赖里去掉，不会换成另一个版本。

插件 ID：`io.github.primer1889.dependencies`  
JitPack 坐标：`com.github.Primer1889.aabResPlugin:dependencies:dependencies-1.0.3`  
入口：`com.aabres.dependencies.DependenciesPlugin`

Gradle 自己的 `dependencies {}` 用来声明依赖，所以拦截列表的配置块叫 `dependencyBan`。

## 接入

插件发布在 [JitPack](https://jitpack.io)。这个仓库按 tag 单独构建一个插件，对外坐标是 `com.github.Primer1889.aabResPlugin:dependencies`，版本是 git tag `dependencies-1.0.3`。插件 ID 是 `io.github.primer1889.dependencies`，要在 `settings.gradle.kts` 里把这个 ID 映射到该坐标。

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("com.github.Primer1889.aabResPlugin") }
        }
    }
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "io.github.primer1889.dependencies") {
                useModule("com.github.Primer1889.aabResPlugin:dependencies:${requested.version}")
            }
        }
    }
}
```

```kotlin
plugins {
    id("com.android.application")
    id("io.github.primer1889.dependencies") version "dependencies-1.0.3"
}

dependencyBan {
    enable = true
    logResolved = false
    add("com.android.plugin:res")
    add("com.android.plugin:res:1.0.0")
    remove("com.android.plugin:res:1.0.0")
    addFile("banned-dependencies.txt")
}
```

`com.android.application`、`com.android.library`、`com.android.dynamic-feature`、`com.android.test` 都可以用。每个变体的 `pre<Variant>Build` 会依赖 `dependencies<Variant>Check`，所以 `assemble` 和 `bundle` 在编译前就会拦下禁止的库。

## 配置

写在当前 module 的 `dependencyBan {}` 里。不写 `enable` 时默认开启。

| 配置 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `enable` | `Boolean` | `true` | 是否拦截。`false` 时不解析依赖树，也不从打包依赖里移除。检查任务仍会执行，只打印该变体已关闭拦截 |
| `logResolved` | `Boolean` | `false` | 是否列出解析到的全部依赖。`false` 时只打印扫描数量和被移除的库 |
| `add` | 方法 | — | 增加 `group:name` 或 `group:name:version`。可以一次传多条，重复添加只保留一条 |
| `remove` | 方法 | — | 按同一条坐标删掉规则。列表里没有这条时什么也不做 |
| `addFile` | 方法 | — | 读入一份拦截列表。路径相对于当前 module，和 `add` / `remove` 按书写顺序混用 |

`enable = false` 只关掉扫描和移除，已经写好的规则还在。改回 `true` 后这些规则继续生效。`logResolved` 只影响日志，不改变移除结果。

## 规则

一条规则是下面两种写法之一：

| 写法 | 作用 |
| --- | --- |
| `com.android.plugin:res` | 拦截这个库的全部版本 |
| `com.android.plugin:res:1.0.0` | 只拦截 `1.0.0`。`1.0` 和 `1.0.1` 不算命中 |

没有通配符。`group`、`name`、`version` 都要写完整，版本按字符串比较。

同一个库可以同时有模块规则和版本规则。报错时如果版本规则命中，显示版本规则。`remove("com.android.plugin:res:1.0.0")` 只删掉这一条，模块规则还在，`1.0.0` 仍会被拦住。

重复 `add` 只保留一条。`remove` 按坐标删除，列表里没有这条时什么也不做。

## 列表文件

`addFile` 的路径相对于当前 module。文件可以和构建脚本里的 `add` / `remove` 混用，按书写顺序生效。后写的 `remove` 可以删掉文件里先加进来的规则。

```text
# 一行一条。空行和 # 开头的行会忽略
com.android.plugin:res
com.android.plugin:res:1.0.0

# 删掉上面的版本规则，模块规则仍然有效
-com.android.plugin:res:1.0.0
```

文件不存在，或某一行不是合法坐标时，构建失败，并带上文件路径和行号。

## 扫描范围

每个变体看两棵已经解析完的树：

- `compileClasspath`：`implementation`、`api`、`compileOnly`，以及对应变体的依赖
- `runtimeClasspath`：打进 APK / AAB / AAR 的运行时依赖

传递依赖也在里面。工程模块本身（`project(":foo")`）没有 Maven 坐标，不参与匹配；它带进来的外部库仍会检查。

单元测试和 androidTest 的 classpath 不在这次扫描里。`annotationProcessor` 也不在。

配置在工程评估完后打到控制台。扫描任务打印编译和运行时依赖的数量，以及从打包依赖中移除的库。`logResolved = true` 时再列出解析到的每一条依赖。构建不会因为命中而停止：

```text
[dependencies] apply :app
[dependencies] 配置 enable=true logResolved=true
[dependencies] 拦截 2 条
[dependencies]   com.android.plugin:res
[dependencies]   com.android.plugin:res:1.0.0
[dependencies] release compileClasspath 扫描 40 个
[dependencies]   androidx.appcompat:appcompat:1.7.0
[dependencies] release runtimeClasspath 扫描 38 个
[dependencies]   com.android.plugin:res:1.0.0
[dependencies] release 排除 1 个，已从打包依赖中移除
[dependencies]   com.android.plugin:res:1.0.0  命中 com.android.plugin:res
[dependencies]     runtimeClasspath: androidx.appcompat:appcompat:1.7.0 -> com.android.plugin:res:1.0.0
[dependencies] release 处理完成，规则 2 条
```

`logResolved = false` 时，上面两条 classpath 只保留「扫描 N 个」，不再逐条列出依赖。被移除的库仍然打印。

只出现在编译 classpath、没有进入运行时的库不会打进产物，也不会被移除。没有命中时，排除数量是 0。

单独跑某个变体：

```bash
./gradlew :app:dependenciesReleaseCheck
```

## 发布

JitPack 按 git tag 构建，不上传 Maven Central，也不需要 GPG。推送到 `dev/dependencies`，且改动落在 `dependencies/**`、`jitpack.yml` 或 `.github/workflows/dependencies.yml` 时，工作流会把补丁版本加一，提交后打 tag `dependencies-1.0.3` 这种名字，再等 JitPack 构建完成。仓库里还有别的插件，所以 tag 带 `dependencies-` 前缀。发布坐标是 `com.github.Primer1889.aabResPlugin:dependencies:<tag>`。

仓库根目录的 `jitpack.yml` 用 JDK 17 和 Gradle 8.11.1，在 `dependencies` 目录执行 `publishToMavenLocal`。JitPack 传入的 `-Pversion` 就是这个 tag。

本地检查安装到本机 Maven 仓库的产物：

```bash
gradle publishToMavenLocal
```

不传 `-Pversion` 时，版本是 `build.gradle.kts` 里的 `publishedVersion`。
