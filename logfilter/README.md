# logfilter

Gradle Settings 插件。构建时按前缀丢掉日志行，命令行和 Android Studio 的构建窗口都会生效。

不调用 AGP API。Gradle 7.5+（对应 AGP 7.4+）和 Gradle 8（AGP 8）用同一套日志挂钩，已在 AGP 7.x、8.x 上验证。

插件 ID：`io.github.primer1889.logfilter`  
JitPack 坐标：`com.github.Primer1889.aabResPlugin:logfilter:logfilter-1.0.10`  
入口：`com.vimedia.plugin.log.LogWhitelistPlugin`

## 接入

插件发布在 [JitPack](https://jitpack.io)。这个仓库按 tag 单独构建一个插件，对外坐标是 `com.github.Primer1889.aabResPlugin:logfilter`，版本是 git tag `logfilter-1.0.10`。入口实现的是 `Plugin<Settings>`，要写在使用方工程的 `settings.gradle.kts` 里，配置阶段的日志也能滤到。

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
            if (requested.id.id == "io.github.primer1889.logfilter") {
                useModule("com.github.Primer1889.aabResPlugin:logfilter:${requested.version}")
            }
        }
    }
}

plugins {
    id("io.github.primer1889.logfilter") version "logfilter-1.0.10"
}
```

`gradle.properties`：

```properties
enableLogWhitelist=true
```

属性不是 `true` 时插件直接返回，不改 Gradle 日志链。

过滤前缀写在工程根目录的 `app/pluginConfig/common/log-whitelist.txt`。文件不存在会让本次配置失败。空行和 `#` 开头的行跳过，其余每一行是一个前缀：日志去掉 ANSI 颜色码和换行并 `trim` 之后，只要 `startsWith` 命中其中任一行，这一行就不输出。`System.out.println` 在变成日志事件之前就按行丢掉。Gradle 会把同一条事件同时交给命令行和 Android Studio，只拦其中一条时，IDE 里仍看得到。带颜色的 `println` 会在正文前带上 `\033[33;2m` 这种码，匹配时按去掉颜色码后的正文判断。正文里再换行时，颜色码还没出现 `\033[0m` 之前的后续行一起丢掉。

```text
# 丢掉 Transform 和资源处理的进度行
Transforming
> Task :app:processDebugResources
```

名字里的 whitelist 是历史叫法。文件里列的是要丢掉的前缀，不是要保留的前缀。

## 实现

Gradle 没有公开的「拦截全部控制台输出」API。插件在 `Settings.apply` 里从 `Gradle.getServices()` 取出内部服务 `org.gradle.internal.logging.sink.OutputEventListenerManager`，用动态代理换掉它的两个 `OutputEventListener`。

```text
Settings.apply
  读 enableLogWhitelist、读前缀文件
  OutputEventListenerManager
    renderer  ← 代理（命令行控制台）
    other     ← 代理（Android Studio / Tooling API）
         │
         ▼
  LogWhitelistHandler.onOutput
    按事件类型决定丢掉或转给原来的 listener
```

两条路径必须都包：

- `renderer` 是命令行走的监听器，字段是 `final`。反射拿不到写入权限，用 `sun.misc.Unsafe.putObject` 按字段偏移写进去，写完再读一次，对不上就失败。
- `other` 是 IDE / Tooling API 走的监听器，不经过 `renderer`。漏掉这一层时，Android Studio 的构建日志看起来像没有过滤。这里用 manager 自己的 `setListener` 替换；`other` 为空则跳过，替换失败也吞掉，避免 IDE 路径的内部差异把命令行过滤一起带崩。

代理的 `InvocationHandler` 带标记 `log-whitelist-plugin` 和版本号。同版本再次进入（重复 apply、配置阶段重入）只更新前缀、清计数、清空行缓冲，不再套一层代理。遇到旧版本或另一套 `console-log-whitelist` 包装时，先取出它保存的原始 listener，再在原始对象外包新代理。

IDE 那一层只过滤、不计数，避免同一条日志在命令行和 IDE 各算一次。

### 事件怎么滤

`onOutput` 按事件类名分支。任何分支抛异常都原样转发，过滤逻辑出错不能把构建日志吃掉。

| 事件 | 处理 |
| --- | --- |
| `LogEvent` | 拼上 `message` 和异常栈。看第一条非空行，命中则整条事件丢掉，多行栈按行计数。 |
| `ProgressStartEvent` | 看 `loggingHeader`（没有则用 `description`）和 `status`。命中则丢掉，并且不记录 `progressOperationId`。 |
| `ProgressEvent` / `ProgressCompleteEvent` | start 被丢弃的 id，后续事件一律丢。`status` 再命中也丢。`Complete` 时把 id 从放行集合里移除。 |
| `StyledTextOutputEvent` | 控制台富文本按 span 碎片到达，一行视觉文本可能拆成多个事件。按线程拼进缓冲区，遇到换行再按行判断；和被丢行有重叠的事件整段丢掉，末尾还没换行的内容留在缓冲里。 |
| `EndOutputEvent` | 先把各线程缓冲的尾巴刷掉，再原样转发。 |
| 其他 | 原样转发。 |

前缀判断：先去掉 CSI 颜色码（`ESC [` 开头、字母结尾），再去掉 `\r`、`\n` 后 `trim`。空行，以及以 `[log-whitelist]` 开头的总结行，永不丢弃。

`StyledTextOutputEvent` 的缓冲是 `ThreadLocal`。每个缓冲同时放进一个并发集合，结束时可以扫到所有线程里还没换行的尾巴。前缀列表用 `AtomicReference` 整体替换，过滤计数用 `AtomicInteger`。

### 结束时的总结

`buildFinished` 回调里控制台经常已经不再接收输出，所以这里只把报告标记置上，不直接打印。等下一条真正送出去的日志——通常是 `BUILD SUCCESSFUL` / `BUILD FAILED`，或 `CONFIGURE SUCCESSFUL` / `CONFIGURE FAILED`——再写总结：当前前缀列表、过滤条数、能读到时附上 `com.android.Version.ANDROID_GRADLE_PLUGIN_VERSION`。版本不是 7.x / 8.x 时追加一句「当前只验证过 AGP 7.x 和 8.x」。

总结是一条合成的 `LogEvent`，级别 `QUIET`，类别名 `log-whitelist`。命令行路径把它交给 manager 的 broadcaster，这样它走原始输出，不会被自己刚换上的代理再滤一遍；broadcaster 为空时退回转给原始 listener。发送期间用 `ThreadLocal` 标记「正在自发日志」，这段时间内的 `onOutput` 直接转发。

## 发布

JitPack 按 git tag 构建。推送到 `dev/loginfilter`，且改动落在 `logfilter/**`、`jitpack.yml` 或 `.github/workflows/logfilter.yml` 时，工作流会把补丁版本加一，提交后打 tag `logfilter-1.0.10` 这种名字，再等 JitPack 构建完成。仓库里还有别的插件，所以 tag 带 `logfilter-` 前缀。发布坐标是 `com.github.Primer1889.aabResPlugin:logfilter:<tag>`。`rremove-` 开头的 tag 仍只构建 rremove。

仓库根目录的 `jitpack.yml` 用 JDK 17 和 Gradle 8.11.1，按 tag 前缀进入对应目录执行 `publishToMavenLocal`。JitPack 传入的 `-Pversion` 就是这个 tag。

本地检查安装到本机 Maven 仓库的产物：

```bash
gradle publishToMavenLocal
```

不传 `-Pversion` 时，版本是 `build.gradle.kts` 里的 `publishedVersion`。
