# rremove

打包时扫描 APK / AAB 里的全部 R 类，删除同时满足下面两个条件的字段：

1. 字段名命中 `removeList`（通配符或正则）
2. 这个字段没有被其它代码引用

R 类自己的 `<clinit>` 给字段赋值不算引用。`com.tencent.turingfd.sdk.R.drawable.vigame_button_download` 这种字段，如果包里没有 `sget` 读它，就会从 dex 里删掉。资源表 `resources.arsc` 不动，只删 R 字段。

插件 ID：`io.github.primer1889.rremove`  
Maven 坐标：`io.github.primer1889:rremove:1.0.0`  
入口：`com.aabres.rremove.RRemovePlugin`

兼容 AGP 7+ / 8+。`assemble` 和 `bundle` 会自动带上这个变换。

## 接入

插件发布在 Maven Central，没有发布到 Gradle Plugin Portal。`pluginManagement.repositories` 里 `mavenCentral()` 要放在 `gradlePluginPortal()` 前面。

```kotlin
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
```

`app/build.gradle.kts`：

```kotlin
plugins {
    id("com.android.application")
    id("io.github.primer1889.rremove") version "1.0.0"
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

一条规则只要命中下面任一写法即可：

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

引用只看 dex 里的字段指令。`Resources.getIdentifier("vigame_button_download", ...)` 用的是字符串，不算字段引用。反射读字段同样不算。

## 报告

每个变体写一份报告，构建日志里也会打印同一份内容。

```text
app/build/outputs/apk/archives/rremove-release-apk.txt
app/build/outputs/apk/archives/rremove-release-bundle.txt
```

```text
# rremove 删除报告
kind: APK
file: app-release.apk
rules: vigame*
dex: classes.dex, classes2.dex, classes4.dex
R classes: 86
removed: 1
kept: 1

## 已删除
com.tencent.turingfd.sdk.R.drawable.vigame_button_download = 0x7f0803a8 (classes4.dex)

## 命中规则但仍被引用，未删除
com.tencent.turingfd.sdk.R.drawable.vigame_splash_bg = 0x7f09061c (classes4.dex)
  com.example.SplashActivity.onCreate
```

改过 dex 的 APK 会用当前变体的签名配置重新签名。AAB 用同一套 keystore 做 JAR 签名。没有签名配置时仍然输出包，但需要自己再签一次才能安装。

## 发布

与 `resguard-plugin` 相同，使用 `com.vanniktech.maven.publish` 上传到 Maven Central 命名空间 `io.github.primer1889`。在 `rremove` 目录执行：

```bash
gradle publishAndReleaseToMavenCentral
```

凭证和 GPG 不要写进仓库，配置见 `resguard-plugin/PUBLISHING.md`。推送到 `dev/rremove` 且改动落在 `rremove/**` 时，`.github/workflows/rremove.yml` 会把补丁版本加一后发布。
