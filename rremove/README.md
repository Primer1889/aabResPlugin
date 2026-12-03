# rremove

AGP 8+ 的 R 类瘦身插件，对应 ByteX [shrink-r-plugin](https://github.com/bytedance/ByteX/tree/master/shrink-r-plugin) 在 dex 之前的处理方式。AGP 8 已经去掉 Transform API，这里改用 `ScopedArtifact.CLASSES`，在 d8/R8 之前拿到工程和依赖里的 class。

名单里的字段按下面的规则从 R 类删掉：

- int 字段能读到常量（`static final` 的常量，或 `<clinit>` 里的赋值）：先把其它类的 `GETSTATIC` 换成 `LDC`，字段不再被使用，然后删除。
- 没有任何引用的字段直接删除。
- 读不到常量，但又被 `PUTSTATIC` 等方式使用的字段保留。

`com.tencent.turingfd.sdk.R.drawable.vigame_button_download` 这种非 final 字段也能处理。R 类自己的 `<clinit>` 赋值不算引用。资源表不改。

插件 ID：`io.github.primer1889.rremove`  
Maven 坐标：`io.github.primer1889:rremove:1.0.0.1`  
入口：`com.aabres.rremove.RRemovePlugin`

`assemble` 和 `bundle` 都会走这次 class 变换，不用再改打好的 APK。

## 接入

插件发布在 Maven Central，没有发布到 Gradle Plugin Portal。`pluginManagement.repositories` 里 `mavenCentral()` 要放在 `gradlePluginPortal()` 前面。

```kotlin
plugins {
    id("com.android.application")
    id("io.github.primer1889.rremove") version "1.0.0.1"
}

rremove {
    enable = true
    removeList = setOf(
        "vigame*"
    )
}
```

`removeList` 为空时不删除任何字段。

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

## 报告

每个变体一份，构建日志里也会打印同一份内容。

```text
app/build/outputs/apk/archives/rremove-release.txt
```

```text
# rremove 删除报告
variant: release
stage: classes
rules: vigame*
R classes: 86
removed: 2
kept: 1

## 已删除
com.tencent.turingfd.sdk.R.drawable.vigame_button_download = 0x7f0803a8 (com/tencent/turingfd/sdk/R$drawable) inlined
com.tencent.turingfd.sdk.R.drawable.vigame_unused = 0x7f0803a9 (com/tencent/turingfd/sdk/R$drawable) unreferenced

## 命中规则但仍被使用，未删除
com.tencent.turingfd.sdk.R.id.vigame_kept = 0x7f090001 (com/tencent/turingfd/sdk/R$id)
  com.example.Writer.write
```

`inlined` 表示原来有引用，已经换成常量再删字段。`unreferenced` 表示本来就没有引用。

## 发布

与 `resguard-plugin` 相同，使用 `com.vanniktech.maven.publish` 上传到 Maven Central 命名空间 `io.github.primer1889`。在 `rremove` 目录执行：

```bash
gradle publishAndReleaseToMavenCentral
```

凭证和 GPG 不要写进仓库，配置见 `resguard-plugin/PUBLISHING.md`。推送到 `dev/rremove` 且改动落在 `rremove/**` 时，`.github/workflows/rremove.yml` 会把补丁版本加一后发布。
