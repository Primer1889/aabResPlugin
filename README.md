# Android Plugin

<p align="center">
  <img src="docs/banner.png" alt="aabResPlugin">
</p>

## 工程结构

```text
aabResPlugin/
├── app/                 示例 Android 应用，本地联调插件
├── resguard-plugin/     资源混淆插件，独立 Gradle 工程
├── logfilter/           构建日志过滤插件，独立 Gradle 工程
├── rremove/             R 类瘦身插件，独立 Gradle 工程
├── dependencies/        依赖拦截插件，独立 Gradle 工程
├── metaRemove/          移除 DebugMetadata 的插件，独立 Gradle 工程
├── .github/workflows/   推送到对应分支后发布
├── settings.gradle.kts  include :app，并用 includeBuild 引入插件
└── gradle.properties    示例应用的 Android / Gradle 开关
```

`settings.gradle.kts` 里的 `includeBuild` 把插件源码挂进示例工程。本地改插件后，`:app` 里不用写版本号就能用到当前源码。对外使用时，这些插件都从 JitPack 解析。

| 目录 | 作用 | 插件 ID | 说明 |
| --- | --- | --- | --- |
| `resguard-plugin` | 混淆 APK / AAB 的资源路径、文件名，并按规则改资源条目名 | `io.github.primer1889.resguard` | [resguard-plugin/README.md](resguard-plugin/README.md) |
| `logfilter` | Settings 插件。按前缀丢掉构建日志，命令行和 Android Studio 都生效 | `io.github.primer1889.logfilter` | [logfilter/README.md](logfilter/README.md) |
| `rremove` | AGP 8+。在 dex 之前删除 `removeList` 里没有外部引用的 R 字段 | `io.github.primer1889.rremove` | [rremove/README.md](rremove/README.md) |
| `dependencies` | 扫描变体依赖树，拦截配置列表里的库或指定版本 | `io.github.primer1889.dependencies` | [dependencies/README.md](dependencies/README.md) |
| `metaRemove` | AGP 8+。在 dex 之前移除命中包名前缀的类上的 `@DebugMetadata` | `io.github.primer1889.metaremove` | [metaRemove/README.md](metaRemove/README.md) |
| `app` | `com.android.application` 示例模块，用来跑上面的插件 | — | `app/build.gradle.kts` |

每个插件目录都是单独的 Gradle 工程，自带 `settings.gradle.kts` 和 `build.gradle.kts`。这些插件都由 JitPack 按 git tag 构建。

## 发布

| 工作流 | 触发分支 | 监听路径 |
| --- | --- | --- |
| `.github/workflows/resguard.yml` | `dev/resguard` | `resguard-plugin/**`、`jitpack.yml`、`.github/workflows/resguard.yml` |
| `.github/workflows/logfilter.yml` | `dev/loginfilter` | `logfilter/**`、`jitpack.yml`、`.github/workflows/logfilter.yml` |
| `.github/workflows/rremove.yml` | `dev/rremove` | `rremove/**`、`jitpack.yml`、`.github/workflows/rremove.yml` |
| `.github/workflows/dependencies.yml` | `dev/dependencies` | `dependencies/**`、`jitpack.yml`、`.github/workflows/dependencies.yml` |
| `.github/workflows/metaRemove.yml` | `dev/metaRemove` | `metaRemove/**`、`jitpack.yml`、`.github/workflows/metaRemove.yml` |

这些工作流都会把补丁版本加一，然后分别打 tag `resguard-<version>`、`logfilter-<version>`、`rremove-<version>`、`dependencies-<version>`、`metaRemove-<version>`，由 JitPack 构建。

## 示例应用

在仓库根目录执行。资源混淆任务名是 `resGuard<Variant>Apk` 和 `resGuard<Variant>Bundle`，具体配置和产物说明见 [resguard-plugin/README.md](resguard-plugin/README.md)。

```bash
./gradlew :app:resGuardReleaseApk
./gradlew :app:resGuardReleaseBundle
```

## License

MIT
