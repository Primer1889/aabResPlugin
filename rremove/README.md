# rremove

AGP 8+ 的 R 类瘦身插件，对应 ByteX [shrink-r-plugin](https://github.com/bytedance/ByteX/tree/master/shrink-r-plugin) 在 dex 之前的处理方式。AGP 8 已经去掉 Transform API，这里改用 `ScopedArtifact.CLASSES`，在 d8/R8 之前拿到工程和依赖里的 class。

名单里的字段同时满足下面两条才从 R 类删掉：

1. 字段名命中 `removeList`
2. 没有任何外部引用

R 类自己的 `<clinit>` 给字段赋值不算外部引用。只要还有 `GETSTATIC` 或其它字段指令，字段就保留。资源表不改。

插件 ID：`io.github.primer1889.rremove`  
JitPack 坐标：`com.github.Primer1889.aabResPlugin:rremove:rremove-1.0.9`  
入口：`com.aabres.rremove.RRemovePlugin`

`assemble` 和 `bundle` 都会走这次 class 变换，不用再改打好的 APK。

## 接入

插件发布在 [JitPack](https://jitpack.io)。这个仓库按 tag 单独构建一个插件，对外坐标是 `com.github.Primer1889.aabResPlugin:rremove`，版本是 git tag `rremove-1.0.9`。插件 ID 是 `io.github.primer1889.rremove`，要在 `settings.gradle.kts` 里把这个 ID 映射到该坐标。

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
            if (requested.id.id == "io.github.primer1889.rremove") {
                useModule("com.github.Primer1889.aabResPlugin:rremove:${requested.version}")
            }
        }
    }
}
```

```kotlin
plugins {
    id("com.android.application")
    id("io.github.primer1889.rremove") version "rremove-1.0.9"
}

rremove {
    enable = true
    removeList = setOf(
        "vigame*"
    )
    // 可填文件路径，文件按行读取；也可直接填字符串列表。
    instrumentationExcludes = listOf(
        "com/applovin/impl/c5",
        "com/applovin/impl/l4",
        "com/applovin/impl/z4",
        "com/applovin/impl/x4",
        "com/applovin/impl/sj",
        "com/mbridge/msdk/config/component/wei/monitor/a",
        "com/mbridge/msdk/setting/util/a",
        "com/mbridge/msdk/setting/util/b",
        "com/mbridge/msdk/setting/b",
        "com/mbridge/msdk/setting/h",
        "com/vivo/mobilead/antifraud/l111l11111lIl/l1111l111111Il",
        "com/vietnq308/obf/kL2",
        "com/vietnq308/obf/kd0$a",
        "com/vietnq308/obf/mL2",
        "com/vietnq308/obf/c53",
        "com/vietnq308/obf/zR2",
        // 也支持通配符
        // "com/applovin/impl/*",
        // "com/mbridge/msdk/setting/**"
    )

    // 也可以从文件读取，每行一个 class 路径：
    // instrumentationExcludes = "config/asm-excludes.txt"
}
```

`removeList` 为空时不删除任何字段。

`instrumentationExcludes` 支持文件路径或字符串列表。每项使用 class 的内部路径匹配当前类，例如 `com/applovin/impl/c5`；不需要加 `.class`。支持通配符，例如 `com/applovin/impl/*` 匹配一层，`com/mbridge/msdk/setting/**` 匹配任意层级。传入文件时按行读取，空行会忽略，然后逐项添加到 `variant.instrumentation.excludes`。

插件应用后会打印 `RRemoveExtension` 配置，日志包含：

```
[rremove] 配置 enable=true, removeList=[vigame*], instrumentationExcludes=..., resolvedExcludes=...
```

`resolvedExcludes` 是文件按行读取或列表展开后，实际写入 `variant.instrumentation.excludes` 的结果。

## 规则

一条规则命中下面任一写法即可：

- 字段名：`vigame_button_download`
- `类型.字段名`：`drawable.vigame_button_download`
- 全名：`com.tencent.turingfd.sdk.R.drawable.vigame_button_download`

通配符：

- `*` 匹配任意长度
- `?` 匹配一个字符
- `regex:` 后面是 Java 正则，并且要匹配整段名字

```kotlin
removeList = setOf(
    "vigame*",
    "drawable.vigame*",
    "regex:^btn_.*"
)
```

`vigame*` 命中 `vigame_button_download`，不命中 `ap_vigame_close`。`*vigame*` 才会命中中间带 vigame 的名字。

`Resources.getIdentifier("vigame_button_download", ...)` 用的是字符串，不算字段引用。反射读字段同样不算。

## 实现原理

处理发生在 **class 文件**上，位于 javac 之后、d8/R8 之前。打好的 APK 不再拆开重写，签名和对齐保持 AGP 原来的结果。`assemble` 和 `bundle` 用的是同一份 class，所以两个产物都会带上这次瘦身。

```text
javac 与依赖 jar
        │
        ▼
rremove<Variant>Classes
  ScopedArtifact.CLASSES，范围是工程 + 全部依赖
        │
        ▼
d8 / R8
        │
        ▼
APK / AAB
```

ByteX shrink-r 挂的是旧 `Transform` API。AGP 8 已去掉这个 API，插件改用 `variant.artifacts.forScope(ALL).toTransform(ScopedArtifact.CLASSES)`。任务同时收到 class 目录和依赖 jar，先读目录再读 jar，同路径只保留先出现的那份。`META-INF/services/` 会把多份内容拼在一起，其它条目同名时保留第一份。

类是否为 R 类只看内部名的最后一段：`R`，或以 `R$` 开头，例如 `com/tencent/turingfd/sdk/R$drawable`。

### 第一遍：收集

用 ASM 扫全部 class，不改字节码。

命中 `removeList` 的 **static** 字段才进入候选。没命中的字段不参与删除判断。int 常量记在报告里，有两个来源：

- 字段上的 `ConstantValue`，对应 `public static final int`
- `<clinit>` 里紧挨着 `PUTSTATIC` 的上一条整型常量，对应 AGP 8 `nonFinalResIds` 生成的 `public static int`。认 `ICONST`、`BIPUSH`、`SIPUSH`、`LDC`

引用只统计字节码里的字段指令。定义类自己的 `<clinit>` 用 `PUTSTATIC` 给字段赋值，这是初始化，不算外部引用。其它 `GETSTATIC`、`PUTSTATIC`、`GETFIELD`、`PUTFIELD` 都算外部引用。另外记下有没有人把这个 R 类当成类型来用：调用它的方法、`NEW` / `CHECKCAST`，或 `LDC` 一个类字面量。这些用来判断类文件能不能整份丢掉。

### 删除条件

两条都要满足，顺序是先匹配名单，再看引用：

1. 字段名命中 `removeList`
2. 没有任何外部引用

命中名单但仍有外部引用的字段保留，不写入删除报告，也不把 `GETSTATIC` 改成 `LDC`。

### 第二遍：回写

只重写含有被删字段的 R 类。其余 class 原样复制。

对要改的类：

1. 从字段表删掉这些字段
2. 在 `<clinit>` 里删掉对应的 `PUTSTATIC`。上一条若是给它准备的整型常量，一并删掉
3. `<clinit>` 只剩 `RETURN` 时，把这个方法也去掉

某个 R 类的字段被删光，并且没有别的类把它当类型引用时，这个 class 文件不再写入输出 jar。还留着字段，或仍被当成类型使用时，类文件保留。

资源表、`resources.arsc`、XML 都不改。删掉的是 R 类里的字段，不是资源本身。

## 报告

每个变体一份，只写入下面这个文件，不打印到构建日志。

```text
app/build/outputs/apk/archives/rremove-release.txt
```

```text
# rremove 删除报告
variant: release
stage: classes
rules: vigame*
R classes: 86
removed: 1

## 已删除
com.tencent.turingfd.sdk.R.drawable.vigame_unused = 0x7f0803a9 (com/tencent/turingfd/sdk/R$drawable) unreferenced
```

被删字段都标 `unreferenced`。命中名单但仍被引用的字段不会出现在这份报告里。

## 发布

JitPack 按 git tag 构建，不上传 Maven Central，也不需要 GPG。推送到 `dev/rremove`，且改动落在 `rremove/**`、`jitpack.yml` 或 `.github/workflows/rremove.yml` 时，工作流会把补丁版本加一，提交后打 tag `rremove-1.0.9` 这种名字，再等 JitPack 构建完成。仓库里还有别的插件，所以 tag 带 `rremove-` 前缀。发布坐标是 `com.github.Primer1889.aabResPlugin:rremove:<tag>`。

仓库根目录的 `jitpack.yml` 用 JDK 17 和 Gradle 8.11.1，在 `rremove` 目录执行 `publishToMavenLocal`。JitPack 传入的 `-Pversion` 就是这个 tag。

本地检查安装到本机 Maven 仓库的产物：

```bash
gradle publishToMavenLocal
```

不传 `-Pversion` 时，版本是 `build.gradle.kts` 里的 `publishedVersion`。
