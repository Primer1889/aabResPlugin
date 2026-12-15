# resguard-plugin

Android Gradle 资源混淆打包插件，兼容 **AGP 7+ / AGP 8+**，
支持对 **APK** 与 **AAB**（App Bundle）做资源路径、文件名混淆，并按名称规则改写资源表里的条目名。

仓库结构和另外两个插件见 [../README.md](../README.md)。

## 快速使用

插件发布在 [JitPack](https://jitpack.io)。这个仓库按 tag 单独构建一个插件，对外坐标是 `com.github.Primer1889.aabResPlugin:resguard`，版本是 git tag `resguard-1.0.23`。插件 ID 是 `io.github.primer1889.resguard`。

| 说明 | 值 |
|---|---|
| Gradle 插件 ID | `io.github.primer1889.resguard` |
| JitPack 坐标 | `com.github.Primer1889.aabResPlugin:resguard:resguard-1.0.23` |

**1. `settings.gradle.kts`：** 把插件 ID 映射到 JitPack 模块。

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
            if (requested.id.id == "io.github.primer1889.resguard") {
                useModule("com.github.Primer1889.aabResPlugin:resguard:${requested.version}")
            }
        }
    }
}
```

**2. app 模块 `build.gradle.kts`：** 应用插件并写明版本。

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("io.github.primer1889.resguard") version "resguard-1.0.23"
}

resGuard {
    enable = true
    verbose = false
    whiteList = setOf(
        "res/mipmap*/ic_launcher*",
        "res/drawable*/ic_launcher*"
    )
    // 命中的资源条目名改成短名，不限 id / string 等类型。数值 ID 不变。
    idObfuscateList = setOf(
        "vigame*"
    )
    // 可选。正则删除资源表里的文件路径，APK / AAB 共用。默认不启用，下面任选一种。
    // arscRemoveList = setOf("mipmap-anydpi-v26")
    // arscRemoveList = setOf("""res/mipmap-anydpi-v26/ic_launcher\..*""")
    // arscRemoveList("mipmap-anydpi-v26", """res/drawable-anydpi-v24/.*""")
}
```


## 构建

执行 `resGuard` 开头的任务时，插件会写入 `android.enableResourceOptimizations=false`，关掉 AGP 默认的资源路径缩短。`assembleRelease` 等普通打包不会改这个开关。不需要再在 `gradle.properties` 里手工添加。配置成功时日志包含：

```
[ResGuard] 配置了 android.enableResourceOptimizations=false
```

---

```bash
# 构建 APK。变体名在中间：resGuard<Variant>Apk
./gradlew :app:resGuardReleaseApk

# 构建 AAB。变体名在中间：resGuard<Variant>Bundle
./gradlew :app:resGuardReleaseBundle

# 兼容旧任务名。变体名在末尾：resGuardBundle<Variant>
# 与 resGuardReleaseBundle 是同一个打包，不会再跑一遍混淆
./gradlew :app:resGuardBundleRelease
```

`debug` 变体对应 `resGuardDebugApk`、`resGuardDebugBundle`，旧名为 `resGuardBundleDebug`。

构建完成后，映射文件输出到：

```
app/build/outputs/resguard/<variantName>/apk-mapping.txt
app/build/outputs/resguard/<variantName>/bundle-mapping.txt
```

映射按三类分开。下面是同一次打包里的样子，路径和文件名每次执行都会变：

```
## res 路径映射
base/res/layout -> base/res/bth

## res 文件名映射
base/res/layout/vigame_splash_layout.xml -> base/res/bth/cfu.xml
style/Theme.App -> style/a

## 资源 ID 映射
id/vigame_splash_container -> id/b
string/vigame_health_title -> string/c
```

- **路径映射、文件名映射**：非白名单 res 文件都会改，和 `idObfuscateList` 无关。每次执行都重新随机。
- **资源 ID 映射**：`idObfuscateList` 只处理 `id` 和 `string`。`style` 没有独立文件，写在文件名映射里。短名按 `a`、`b`、`c` 递增。
- **不会和已有资源撞名**：
  - 新目录名、新文件主名避开包里已有的资源目录、资源类型名和文件主名，并且本次生成的这些短名互不重复。
  - 同一类型里的新条目名不会占用该类型还留着的名字。已经有 `string/a` 时，`string/vigame_health_title` 不会再改成 `string/a`。
  - 不同类型可以同名，例如 `string/a` 和 `id/a` 可以同时存在。
  - 文件型资源的条目名默认跟新文件主名一致。如果这个主名在该类型里已经被占用，条目名会另取一个空闲短名。
- 只改资源表和 XML 里的名称，不改 `0x7f0a05da` 这种数值，因此 `R.id.xxx`、`R.string.xxx` 仍然有效。

## 配置项说明

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `enable` | `Boolean` | `true` | 是否启用资源混淆 |
| `whiteList` | `Set<String>` | 启动图标 | 命中的 **res 文件**不改路径、不改文件名 |
| `idObfuscateList` | `Set<String>` | 空 | 只改 `id`、`string` 里命中的条目名。不限制路径和文件名混淆 |
| `arscRemoveList` | `Set<String>` | 空 | 正则。命中的资源文件路径从资源表删掉，对应文件也从包里删除 |
| `verbose` | `Boolean` | `false` | 是否打印日志信息 |

不写 `whiteList` 时，默认只跳过 `res/mipmap*/ic_launcher*` 和 `res/drawable*/ic_launcher*`。`AndroidManifest.xml`、`resources.arsc`、`resources.pb`、`dex`、`assets`、`lib` 本来就不会进入路径混淆，不必再写进白名单。

白名单通配符：

- `?` 匹配单个字符（不含 `/`）
- `*` 匹配任意数量字符（不含 `/`）
- `**` 匹配任意层级目录

示例（APK / AAB 共用同一写法）：

```
res/drawable*/ic_launcher*
res/*/mtrl_*
```

`idObfuscateList` 使用同样的通配符，匹配的是资源条目名，不是数值 ID：

```
vigame*
id/vigame*
string/vigame*
```

`vigame*` 会改掉 `id`、`string` 里以 `vigame` 开头的名字，例如 `id/vigame_splash_container`、`string/vigame_health_title`。`string/vigame*` 只处理 string，`id/vigame*` 只处理 id。drawable、color 等其它类型不按这条规则改名。路径和文件名仍然覆盖所有非白名单 res 文件。

按原名调用 `Resources.getIdentifier("vigame_health_title", "string", packageName)` 会失效。命中的文件型资源，条目名跟新文件名走。

## 删除资源表中的指定路径

`arscRemoveList` 里每一项都是 Java 正则，对资源文件路径做查找，不要求匹配整段。资源表里的路径写成 `res/mipmap-anydpi-v26/ic_launcher.xml`。APK 与 AAB 共用这一份配置：APK 改 `resources.arsc`，AAB 改 `resources.pb`（`base/res/...` 会先收成 `res/...` 再匹配）。命中的那一项配置值会从资源表删掉，对应文件也从包里删掉。同一条资源的其它密度还在，数值 ID 不变。已经写在 `whiteList` 里的路径，只要命中删除规则，对应配置值和文件仍会删掉。

正则里的 `.` 表示任意一个字符。要匹配文件名里的点，写成 `\.`。三引号字符串里一个反斜杠就够；普通字符串要写成 `\\.`。语法错误会让本次打包失败。多条规则是「或」的关系，命中任意一条即删除。

**整段目录。** `mipmap-anydpi-v26` 删掉该目录下的 xml、png、webp，包含 `ic_launcher_round`。`res/mipmap-mdpi-v4/...`、`res/mipmap-xxhdpi-v4/ic_launcher.png`、`res/mipmap-xxxhdpi-v26/...` 会保留。

```kotlin
arscRemoveList = setOf(
    "mipmap-anydpi-v26"
)
```

**只删 `ic_launcher` 后面带点的文件。** `ic_launcher.xml`、`ic_launcher.png`、`ic_launcher.webp` 会删掉，`ic_launcher_round.xml` 会留下。

```kotlin
arscRemoveList = setOf(
    """res/mipmap-anydpi-v26/ic_launcher\..*"""
)
```

**只删指定后缀。**

```kotlin
arscRemoveList = setOf(
    """res/mipmap-anydpi-v26/ic_launcher\.(xml|png)"""
)
```

**一次写多条，或用方法追加。** 赋值和方法调用可以只选一种。方法调用是在现有集合上追加。

```kotlin
arscRemoveList = setOf(
    "mipmap-anydpi-v26",
    """res/drawable-anydpi-v24/.*"""
)

arscRemoveList("mipmap-anydpi-v26", """res/drawable-anydpi-v24/.*""")

arscRemoveList(listOf("mipmap-anydpi-v26"))
```

映射文件会多一节，列出实际删掉的路径：

```
## 资源值删除
res/mipmap-anydpi-v26/ic_launcher.xml
res/mipmap-anydpi-v26/ic_launcher.png
```

## 发布

JitPack 按 git tag 构建。推送到 `dev/resguard`，且改动落在 `resguard-plugin/**`、`jitpack.yml` 或 `.github/workflows/resguard.yml` 时，工作流会把补丁版本加一，提交后打 tag `resguard-1.0.23` 这种名字，再等 JitPack 构建完成。仓库里还有别的插件，所以 tag 带 `resguard-` 前缀。发布坐标是 `com.github.Primer1889.aabResPlugin:resguard:<tag>`。`logfilter-` 和 `rremove-` 开头的 tag 仍构建各自的插件。

仓库根目录的 `jitpack.yml` 用 JDK 17 和 Gradle 8.11.1，按 tag 前缀进入对应目录执行 `publishToMavenLocal`。JitPack 传入的 `-Pversion` 就是这个 tag。

本地检查安装到本机 Maven 仓库的产物：

```bash
gradle publishToMavenLocal
```

不传 `-Pversion` 时，版本是 `build.gradle.kts` 里的 `publishedVersion`。

## License

MIT
