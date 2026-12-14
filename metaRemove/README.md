# metaRemove

AGP 8+ 插件。在 d8/R8 之前，去掉命中包名前缀的类上的 Kotlin `@DebugMetadata`。

协程会在续体类上写这个运行时注解，里面是原始类名、源文件名、方法名和行号。类名被混淆之后，这些字符串还在。例如：

```java
@DebugMetadata(
    c = "com.mckj.resource.notification2.common.turbo.CommonNotificationRescheduleReceiver$onReceive$1",
    f = "CommonNotificationRescheduleReceiver.kt",
    l = {},
    m = "invokeSuspend"
)
public static final class ooo0O0oo extends SuspendLambda { }
```

`c`、`f`、`m`、`l` 会随注解一起从 class 里删掉。Kotlin 的 `@Metadata` 和方法体保留。协程照常执行，调试器里这条挂起调用不再带源文件和行号。

插件 ID：`io.github.primer1889.metaremove`  
JitPack 坐标：`com.github.Primer1889.aabResPlugin:metaRemove:metaRemove-1.0.0`  
入口：`com.aabres.metaremove.MetaRemovePlugin`

`assemble` 和 `bundle` 都会走这次 class 变换。混淆开或关，产物里都不再带这个注解。

## 接入

插件发布在 [JitPack](https://jitpack.io)。这个仓库按 tag 单独构建一个插件，对外坐标是 `com.github.Primer1889.aabResPlugin:metaRemove`，版本是 git tag `metaRemove-1.0.0`。插件 ID 是 `io.github.primer1889.metaremove`，要在 `settings.gradle.kts` 里把这个 ID 映射到该坐标。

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
            if (requested.id.id == "io.github.primer1889.metaremove") {
                useModule("com.github.Primer1889.aabResPlugin:metaRemove:${requested.version}")
            }
        }
    }
}
```

```kotlin
plugins {
    id("com.android.application")
    id("io.github.primer1889.metaremove") version "metaRemove-1.0.0"
}

metaRemove {
    enable = true
    packagePrefixes = setOf(
        "com.mckj.resource"
    )
}
```

`com.android.application` 和 `com.android.dynamic-feature` 可以用。依赖里的 class 也会处理。库模块自己的 class 会在打进应用时一起处理，在库模块上应用这个插件不会改 AAR。

`packagePrefixes` 为空时不移除任何注解。

## 配置

写在当前 module 的 `metaRemove {}` 里。不写 `enable` 时默认开启。

| 配置 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `enable` | `Boolean` | `true` | 插件开关。`false` 时原样复制 class，报告里写明已关闭 |
| `packagePrefixes` | `Set<String>` | 空 | 包名前缀。命中的类去掉 `@DebugMetadata` |

也可以用方法追加，和赋值写在一起时，赋值会换掉整个集合，方法是往集合里加：

```kotlin
metaRemove {
    packagePrefixes("com.mckj.resource", "com.example.feature")
}
```

## 匹配

一条前缀按包名边界比较。`com.foo` 命中：

- `com.foo.Bar`
- `com.foo.bar.Baz`
- `com.foo.Bar$onReceive$1`

`com.foobar.Baz` 不命中。前缀前后的空格和末尾的 `.` 会去掉。空字符串不匹配任何类。

类在下面任一名字上命中，就会去掉它的 `@DebugMetadata`：

| 名字 | 来源 |
| --- | --- |
| class 的二进制名 | 编译进 class 的类名，包含 `$` 内部类 |
| 注解参数 `c` | 协程记下的原始类名。混淆过的依赖里，类名已经变了，原始包名还在这里 |

上面的例子里，类名是 `com.ngytts.zsewxb$ooo0O0oo`，`c` 仍是 `com.mckj.resource...`。前缀写成 `com.mckj.resource` 或 `com.ngytts` 都会去掉这个注解。

前缀写成业务包名。`com` 这种过短的前缀会带上该包下的依赖。

## 实现位置

处理发生在 **class 文件**上，位于编译之后、d8/R8 之前。

```text
javac / kotlinc 与依赖 jar
        │
        ▼
metaRemove<Variant>Classes
  ScopedArtifact.CLASSES，范围是工程 + 全部依赖
        │
        ▼
d8 / R8
        │
        ▼
APK / AAB
```

任务把 class 目录和依赖 jar 收成一个 jar。先读目录再读 jar，同路径只保留先出现的那份。`META-INF/services/` 会把多份内容拼在一起。

删掉的是类、方法、字段上的 `kotlin.coroutines.jvm.internal.DebugMetadata`。注解里的字符串会从常量池里去掉，避免混淆关闭时还留在 dex 里。

## 报告

每个变体一份，写在下面这个文件里。构建日志只打移除数量。

```text
app/build/outputs/apk/archives/metaRemove-release.txt
```

```text
# metaRemove 移除报告
variant: release
stage: classes
prefixes: com.mckj.resource
classes: 1200
removed: 1

## 已移除
com.ngytts.zsewxb$ooo0O0oo c=com.mckj.resource.notification2.common.turbo.CommonNotificationRescheduleReceiver$onReceive$1
```

`c=` 只在原始类名和二进制名不同时写上。单独跑某个变体：

```bash
./gradlew :app:metaRemoveReleaseClasses
```

## 发布

JitPack 按 git tag 构建，不上传 Maven Central，也不需要 GPG。推送到 `dev/metaRemove`，且改动落在 `metaRemove/**`、`jitpack.yml` 或 `.github/workflows/metaRemove.yml` 时，工作流会把补丁版本加一，提交后打 tag `metaRemove-1.0.0` 这种名字，再等 JitPack 构建完成。仓库里还有别的插件，所以 tag 带 `metaRemove-` 前缀。发布坐标是 `com.github.Primer1889.aabResPlugin:metaRemove:<tag>`。

仓库根目录的 `jitpack.yml` 用 JDK 17 和 Gradle 8.11.1，在 `metaRemove` 目录执行 `publishToMavenLocal`。JitPack 传入的 `-Pversion` 就是这个 tag。

本地检查安装到本机 Maven 仓库的产物：

```bash
gradle publishToMavenLocal
```

不传 `-Pversion` 时，版本是 `build.gradle.kts` 里的 `publishedVersion`。
