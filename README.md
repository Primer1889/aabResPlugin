# aabResPlugin

一个使用 Kotlin 编写的 Android Gradle 资源混淆打包插件，兼容 **AGP 7+ / AGP 8+**，
支持对 **APK** 与 **AAB**（App Bundle）构建产物进行资源路径短名混淆。

## 版本

| 组件 | 版本 |
|---|---|
| Kotlin | 2.1.20 |
| Android Gradle Plugin | 8.7.2 |
| Gradle | 8.11.1 |
| JDK | 17 |

## 工程结构

```
aabResPlugin/
├── settings.gradle.kts              # 根工程（插件可从 Maven Central 或 includeBuild 引入）
├── build.gradle.kts                 # 根构建脚本
├── gradle.properties
├── gradle/wrapper/...
├── resguard-plugin/                 # 资源混淆插件（独立 composite build）
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── src/main/kotlin/com/aabres/resguard/
│       ├── ResGuardPlugin.kt        # 插件入口
│       ├── ResGuardExtension.kt     # DSL 配置
│       ├── ResGuardApkTask.kt       # APK 产物变换任务
│       ├── ResGuardBundleTask.kt    # AAB 产物变换任务
│       └── internal/
│           ├── GlobMatcher.kt       # Ant 风格 glob 匹配
│           ├── NameGenerator.kt     # 短名生成器
│           └── ResObfuscator.kt     # ZIP 重写核心
└── app/                             # 演示接入的示例应用
    ├── build.gradle.kts
    └── src/main/...
```

## 快速使用

### 方式一：Maven Central 依赖（推荐）

插件已发布至 **Maven Central**，坐标如下（Gradle 插件 DSL 会自动解析 marker 与实现 JAR，无需手写 `buildscript` classpath）：

| 说明 | 值 |
|---|---|
| Gradle 插件 ID | `io.github.primer1889` |
| 版本 | `1.0.0`（与发布版本一致） |
| Maven 坐标（实现） | `io.github.primer1889:resguard-plugin:1.0.0` |
| 插件 Marker（由 Gradle 解析） | `io.github.primer1889:io.github.primer1889.gradle.plugin:1.0.0` |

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
    id("io.github.primer1889") version "1.0.0"
}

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
}
```

（APK 与 AAB 共用一套 **`res/...`** 白名单规则即可；AAB 内实际路径为 `base/res/...`，插件会自动与 `res/...` 规则等价匹配，**不必**再写 `base/res/...` 重复项。）

---

### 方式二：Composite build（本仓库 / 插件开发调试）

克隆本仓库后，可用 `includeBuild` 直接依赖本地 `resguard-plugin` 源码，无需 Maven Central 版本号。

**`settings.gradle.kts`：**

```kotlin
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
    includeBuild("resguard-plugin")
}
```

**`app/build.gradle.kts`：** 使用与已发布插件相同的插件 ID；本地 composite 时版本号可省略或由 `resguard-plugin` 工程约定。

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("io.github.primer1889") // version 可省略（随 includeBuild）
}
```

---

### 构建

```bash
# 构建 APK（会自动执行 resGuardReleaseApk）
app:resguard:resGuardReleaseApk

# 构建 AAB（会自动执行 resGuardReleaseBundle）
app:resguard:resGuardReleaseBundle
```

构建完成后，映射文件输出到：

```
app/build/outputs/resguard/<variantName>/apk-mapping.txt
app/build/outputs/resguard/<variantName>/bundle-mapping.txt
```

## 配置项说明

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `enable` | `Boolean` | `true` | 是否启用资源混淆；`false` 时 Task 直通复制，不修改 ZIP |
| `whiteList` | `Set<String>` | 内置启动图标等默认项 | Ant 风格 glob；**res 规则统一写 `res/...`**，AAB 内 `base/res/...` 会自动按同一规则匹配 |
| `verbose` | `Boolean` | `false` | 是否在 Gradle 日志中打印每条映射 |

白名单通配符：

- `?` 匹配单个字符（不含 `/`）
- `*` 匹配任意数量字符（不含 `/`）
- `**` 匹配任意层级目录

示例（APK / AAB 共用同一写法）：

```
res/drawable*/ic_launcher*
res/*/mtrl_*
```

## License

MIT
