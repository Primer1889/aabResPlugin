# aabResPlugin

这个仓库放了三个 Gradle 插件和一个用来本地联调的 Android 示例应用。`resguard-plugin` 和 `logfilter` 发布到 Maven Central 的 `io.github.primer1889`，没有发布到 Gradle Plugin Portal。`rremove` 发布到 JitPack，用法见 [rremove/README.md](rremove/README.md)。

## 工程结构

```text
aabResPlugin/
├── app/                 示例 Android 应用，本地联调插件
├── resguard-plugin/     资源混淆插件，独立 Gradle 工程
├── logfilter/           构建日志过滤插件，独立 Gradle 工程
├── rremove/             R 类瘦身插件，独立 Gradle 工程
├── .github/workflows/   推送到对应分支后发布
├── settings.gradle.kts  include :app，并用 includeBuild 引入三个插件
└── gradle.properties    示例应用的 Android / Gradle 开关
```

`settings.gradle.kts` 里三个 `includeBuild` 把插件源码挂进示例工程。本地改插件后，`:app` 里不用写版本号就能用到当前源码。对外使用时，`resguard-plugin` 和 `logfilter` 从 Maven Central 解析，`rremove` 从 JitPack 解析。

| 目录 | 作用 | 插件 ID | 说明 |
| --- | --- | --- | --- |
| `resguard-plugin` | 混淆 APK / AAB 的资源路径、文件名，并按规则改资源条目名 | `io.github.primer1889` | [resguard-plugin/README.md](resguard-plugin/README.md) |
| `logfilter` | Settings 插件。按前缀丢掉构建日志，命令行和 Android Studio 都生效 | `io.github.primer1889.logfilter` | [logfilter/README.md](logfilter/README.md) |
| `rremove` | AGP 8+。在 dex 之前删除 `removeList` 里没有外部引用的 R 字段 | `io.github.primer1889.rremove` | [rremove/README.md](rremove/README.md) |
| `app` | `com.android.application` 示例模块，用来跑上面的插件 | — | `app/build.gradle.kts` |

每个插件目录都是单独的 Gradle 工程，自带 `settings.gradle.kts` 和 `build.gradle.kts`。`resguard-plugin` 和 `logfilter` 用 `com.vanniktech.maven.publish` 发布到 Maven Central。凭证和 GPG 不要写进仓库，见 [resguard-plugin/PUBLISHING.md](resguard-plugin/PUBLISHING.md)。`rremove` 由 JitPack 按 git tag 构建，见 [rremove/README.md](rremove/README.md)。

## 发布

| 工作流 | 触发分支 | 监听路径 |
| --- | --- | --- |
| `.github/workflows/resguard.yml` | `dev/resguard` | `resguard-plugin/**` |
| `.github/workflows/logfilter.yml` | `dev/loginfilter` | `logfilter/**` |
| `.github/workflows/rremove.yml` | `dev/rremove` | `rremove/**`、`jitpack.yml`、`.github/workflows/rremove.yml` |

`resguard.yml` 和 `logfilter.yml` 会把补丁版本加一，构建后执行 `publishAndReleaseToMavenCentral`，再把版本号提交回仓库。`rremove.yml` 同样先加补丁版本，然后打 tag `rremove-<version>`，由 JitPack 构建。

## 示例应用

在仓库根目录执行。资源混淆任务名是 `resGuard<Variant>Apk` 和 `resGuard<Variant>Bundle`，具体配置和产物说明见 [resguard-plugin/README.md](resguard-plugin/README.md)。

```bash
./gradlew :app:resGuardReleaseApk
./gradlew :app:resGuardReleaseBundle
```

## License

MIT
