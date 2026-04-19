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
├── settings.gradle.kts              # 根工程（includeBuild 引入 resguard-plugin）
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

### 1. 在 `settings.gradle.kts` 中引入插件

```kotlin
pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
    includeBuild("resguard-plugin") // 以 composite build 方式引入
}
```

### 2. 在 app 模块 `build.gradle.kts` 中应用

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("io.github.primer1889")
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
        "res/drawable*/ic_launcher*",
        "base/res/mipmap*/ic_launcher*",
        "base/res/drawable*/ic_launcher*"
    )
}
```

### 3. 构建

```bash
# 构建 APK（会自动执行 resGuardReleaseApk）
./gradlew :app:assembleRelease

# 构建 AAB（会自动执行 resGuardReleaseBundle）
./gradlew :app:bundleRelease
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
| `whiteList` | `Set<String>` | 内置启动图标等默认项 | Ant 风格 glob，命中即不参与混淆 |
| `verbose` | `Boolean` | `false` | 是否在 Gradle 日志中打印每条映射 |

白名单通配符：

- `?` 匹配单个字符（不含 `/`）
- `*` 匹配任意数量字符（不含 `/`）
- `**` 匹配任意层级目录

示例：

```
//apk 混淆白名单路径
res/drawable*/ic_launcher*

//aab 混淆白名单路径
base/res/drawable*/ic_launcher*
META-INF/**
```

## 实现原理

1. **AGP 变体 API**：插件通过 `ApplicationAndroidComponentsExtension.onVariants` 遍历每个
   变体（debug / release / flavor 等），这是 AGP 7.0 起稳定的 API，AGP 8+ 继续沿用。
2. **产物变换 (Artifact Transformation)**：
   - `SingleArtifact.APK` (Directory) 由 `ResGuardApkTask` 通过
     `wiredWithDirectories(...).toTransform(...)` 接入；
   - `SingleArtifact.BUNDLE` (RegularFile) 由 `ResGuardBundleTask` 通过
     `wiredWithFiles(...).toTransform(...)` 接入。
3. **ZIP 重写**：`ResObfuscator` 使用 `java.util.zip` 原生能力，逐条读取 APK/AAB 条目，
   对 `res/` (APK) 与 `base/res/` (AAB) 目录下的非白名单条目做短名映射，保持原压缩方式，
   最后产出与原包结构一致的新 ZIP。
4. **命名策略**：`NameGenerator` 按 `a, b, ..., z, aa, ab, ...` 顺序生成路径与文件名，
   并排除 Windows 保留字与部分关键字。

> **说明**：当前实现负责文件路径重写与映射输出。若需达到 AndResGuard 等级的完整混淆，
> 需要同步更新 `resources.arsc` (APK) 或 `resources.pb` (AAB) 内的 `ResTable_entry`
> 路径索引。`ResObfuscator.Hook` 已预留扩展点，可接入 AAPT2 proto / ARSC 解析器后
> 补全该步骤。

## 提供的任务

应用插件后，每个变体会自动生成以下任务（以 release 为例）：

| 任务 | 作用 |
|---|---|
| `resGuardReleaseApk` | 对 `SingleArtifact.APK` 做资源混淆 |
| `resGuardReleaseBundle` | 对 `SingleArtifact.BUNDLE` 做资源混淆 |

这些任务由 AGP 变体 API 自动串联到构建链中，**无需手动依赖**：执行 `assembleRelease`
或 `bundleRelease` 时会自动运行。

## 开发调试

```bash
# 仅构建插件
./gradlew -p resguard-plugin build

# 查看插件应用后 app 模块的任务
./gradlew :app:tasks --group resGuard
```

## 首次运行须知：生成 Gradle Wrapper JAR

为了保持仓库精简，仓库只提交了 `gradle-wrapper.properties`，没有提交 `gradle-wrapper.jar` 二进制文件。
首次使用时请先用本地已安装的 Gradle 生成一次 wrapper（需要本机 Gradle >= 8.0）：

```bash
# 在工程根目录执行一次即可
gradle wrapper --gradle-version 8.11.1 --distribution-type bin
```

之后就可以统一使用 `./gradlew`（Windows 下 `gradlew.bat`）命令，无需再依赖本地安装。

## License

MIT
