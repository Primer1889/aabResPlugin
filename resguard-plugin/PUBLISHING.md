# 发布到 Maven Central（Central Portal）

本模块使用 [gradle-maven-publish-plugin](https://github.com/vanniktech/gradle-maven-publish-plugin)（`com.vanniktech.maven.publish`），通过 **Sonatype Central Portal 官方 API** 上传，**不再使用**手动配置 `s01` / `ossrh-staging-api` 的 PUT 地址（易出现 400 / 402）。

## 前置条件

1. [Central Portal 账号](https://central.sonatype.org/register/central-portal/#create-an-account)与[已验证的命名空间](https://central.sonatype.org/register/namespace/)（如 `com.aabres`）。
2. [User Token](https://central.sonatype.org/publish/generate-portal-token/)：**不是**网页登录密码。
3. GPG：正式发布需签名（SNAPSHOT 可不签）。见 [GPG 要求](https://central.sonatype.org/publish/requirements/gpg/)。

## Gradle 凭证（与旧 `OSSRH_*` 不同）

插件读取（`~/.gradle/gradle.properties` 或带前缀的环境变量）：

| 属性 | 说明 |
|------|------|
| `mavenCentralUsername` | Portal User Token 用户名 |
| `mavenCentralPassword` | Portal User Token 密码 |
| `signing.*` 或 `signingInMemoryKey*` | 见插件文档 [central.md](https://github.com/vanniktech/gradle-maven-publish-plugin/blob/main/docs/central.md) |

环境变量示例：`ORG_GRADLE_PROJECT_mavenCentralUsername`、`ORG_GRADLE_PROJECT_mavenCentralPassword`。

## 常用任务

在 **`resguard-plugin`** 目录下：

```bash
# 安装到本机 ~/.m2
./gradlew publishToMavenLocal

# 上传到 Central Portal（非 SNAPSHOT 会上传后生成 Deployment，需在网页上 Publish，除非开启自动发布）
./gradlew publishToMavenCentral
# 等价于依赖 publishAllPublicationsToMavenCentralRepository
```

可选：

- **自动发布到 Maven Central**（校验通过后）：在 `mavenPublishing { publishToMavenCentral(automaticRelease = true) }` 或 `gradle.properties` 中设置 `mavenCentralAutomaticPublishing=true`，然后使用 `./gradlew publishToMavenCentral`（详见插件文档）。
- **仅上传并触发自动 release 流程**：`./gradlew publishAndReleaseToMavenCentral`（与 `automaticRelease` 行为以插件当前版本为准）。

上传完成后到 [Deployments](https://central.sonatype.com/publishing/deployments) 查看状态；非自动模式下需手动点 **Publish**。

## 历史说明

- **`SonatypeHost.CENTRAL_PORTAL`**：在 vanniktech **0.33+** 已简化为 `publishToMavenCentral()`；**0.34+** 仅支持 Central Portal。
- 旧名 **`OSSRH_USERNAME` / `publishAllPublicationsToOssrhRepository`** 已由 **`mavenCentralUsername`** / **`publishToMavenCentral`** 替代。

## 使用方依赖（发布后）

`settings.gradle.kts` 的 `pluginManagement.repositories` 含 `mavenCentral()` 或 `gradlePluginPortal()` 即可。

```kotlin
plugins {
    id("io.github.primer1889") version "1.0.1"
}
```
