# aabResPlugin

Android Gradle 资源混淆打包插件，兼容 **AGP 7+ / AGP 8+**，
支持对 **APK** 与 **AAB**（App Bundle）构建产物进行资源路径短名混淆。

## 快速使用

插件已发布至 **Maven Central**，坐标如下：

| 说明 | 值                                            |
|---|----------------------------------------------|
| Gradle 插件 ID | `io.github.primer1889`                       |
| 版本 | `1.0.5`（当前最新版本）                              |
| Maven 坐标（实现） | `io.github.primer1889:resguard-plugin:1.0.5` |

**1. `settings.gradle.kts`：** 必须在 `pluginManagement.repositories` 中包含 **`mavenCentral()`**。本插件**未**发布到 Gradle Plugin Portal，若把 `gradlePluginPortal()` 放在 `mavenCentral()` 之前，可能导致解析失败；建议将 **`mavenCentral()` 放在首位**。

```kotlin
pluginManagement {
    repositories {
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
}
```

**2. app 模块 `build.gradle.kts`：** 应用插件并**写明版本**。

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("io.github.primer1889") version "1.0.9"
}

//插件配置
resGuard {
    enable = true
    verbose = false
    whiteList = setOf(
        "AndroidManifest.xml",
        "resources.arsc",
        "resources.pb",
        "META-INF/**",
        "kotlin/**",
        "assets/**",
        "lib/**",
        "res/mipmap*/ic_launcher*",
        "res/drawable*/ic_launcher*"
    )
    // 命中的资源 ID 名称会被改成短名，例如 vigame_splash_container。数值 ID 不变。
    idObfuscateList = setOf(
        "vigame*"
    )
}
```


## 构建

⚠️ apk 混淆异常

> 需要在根目录 `gradle.properties` 禁用资源优化，生成的 APK 才会正常混淆

```bash
android.enableResourceOptimizations=false
```

---

```bash
# 构建 APK（resGuardReleaseApk）
app:resguard:resGuardReleaseApk

# 构建 AAB（resGuardReleaseBundle）
app:resguard:resGuardReleaseBundle
```

构建完成后，映射文件输出到：

```
app/build/outputs/resguard/<variantName>/apk-mapping.txt
app/build/outputs/resguard/<variantName>/bundle-mapping.txt
```

映射按三类分开：

```
## res 路径映射
res/layout -> res/a

## res 文件名映射
res/layout/activity_main.xml -> res/a/b.xml
style/Theme.App -> style/c

## 资源 ID 映射
id/vigame_splash_container -> id/d
```

`style` 这类没有独立文件的条目名称写在文件名映射里。

## 配置项说明

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `enable` | `Boolean` | `true` | 是否启用资源混淆 |
| `whiteList` | `Set<String>` | 内置启动图标默认项 | 资源混淆白名单，命中的文件不改名 |
| `idObfuscateList` | `Set<String>` | 空 | 资源 ID 名称混淆名单，命中的 `id` 才会改名 |
| `verbose` | `Boolean` | `false` | 是否打印日志信息 |

白名单通配符：

- `?` 匹配单个字符（不含 `/`）
- `*` 匹配任意数量字符（不含 `/`）
- `**` 匹配任意层级目录

示例（APK / AAB 共用同一写法）：

```
res/drawable*/ic_launcher*
res/*/mtrl_*
```

资源 ID 规则同样使用这些通配符，匹配的是 `R.id` 的名称，不是数值：

```
vigame*
id/ad_*
```

`vigame*` 会把 `vigame_splash_container` 改成短名。混淆只改资源表和 XML 里的名称，`0x7f0a070e` 这种数值 ID 保持不变，所以 `findViewById(R.id.xxx)` 仍然有效。用 `Resources.getIdentifier("原名称", "id", packageName)` 按字符串查找的代码会失效。未写入 `idObfuscateList` 的 ID 保持原名。

## License

MIT
