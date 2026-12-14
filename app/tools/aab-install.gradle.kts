/**
 * release / debug 产物可选自动安装并启动（adb）：
 * - AAB：bundletool 生成 universal APKS 再安装（需 bundletool JAR）
 * - APK：adb install -r
 *
 * 配置（gradle.properties 或命令行 -P）：
 * - autoInstall：true 时，debug/release 的 AAB、APK 在对应 resGuard 任务完成后均自动安装并启动
 * - aabBundletoolJar：bundletool JAR 路径（相对 app 模块目录或绝对路径）
 *
 * 说明：不引用 AGP 类型，避免独立脚本编译时缺少 com.android 类路径。
 */

import org.gradle.api.provider.Provider

/** 运行时解析 android.defaultConfig.applicationId（兼容 String / Provider）。 */
private fun org.gradle.api.Project.resolveAndroidApplicationId(): String {
    val androidExt =
        extensions.findByName("android")
            ?: error("未找到 android 扩展（需 com.android.application）")
    val defaultConfig =
        androidExt.javaClass.getMethod("getDefaultConfig").invoke(androidExt)
            ?: error("getDefaultConfig() 返回 null")
    var raw: Any? =
        try {
            defaultConfig.javaClass.getMethod("getApplicationId").invoke(defaultConfig)
        } catch (_: ReflectiveOperationException) {
            null
        }
    if (raw is Provider<*>) {
        raw = raw.get()
    }
    val id = raw as? String
    require(!id.isNullOrBlank()) { "无法解析 android.defaultConfig.applicationId" }
    return id
}

private fun org.gradle.api.Project.runCommand(command: List<String>) {
    logger.lifecycle("[aab-install] 执行命令: ${command.joinToString(" ")}")
    val code =
        ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
            .waitFor()
    require(code == 0) { "[aab-install] 命令失败，退出码: $code" }
}

/** outputs/apk/<variant>/<module>-<variant>.apk；否则取该目录下首个 .apk。 */
private fun org.gradle.api.Project.findVariantApk(variant: String): java.io.File {
    val dir = layout.buildDirectory.get().asFile.resolve("outputs/apk/$variant")
    val conventional = dir.resolve("${project.name}-$variant.apk")
    if (conventional.isFile) {
        return conventional
    }
    val apks =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".apk") }?.sortedBy { it.name }.orEmpty()
    val assembleTask = "assemble${variant.replaceFirstChar { it.uppercaseChar() }}"
    require(apks.isNotEmpty()) {
        "未找到 $variant APK（请先完成 $assembleTask），目录：${dir.absolutePath}"
    }
    if (apks.size > 1) {
        logger.lifecycle("[aab-install] $variant 目录下多个 APK，使用：${apks.first().name}")
    }
    return apks.first()
}

private fun org.gradle.api.Project.buildLaunchAppCommand(): List<String> {
    val applicationId = resolveAndroidApplicationId()
    return listOf(
        "adb",
        "shell",
        "monkey",
        "-p",
        applicationId,
        "-c",
        "android.intent.category.LAUNCHER",
        "1"
    )
}

/** `project.file()` 会把 `F:\...` 当成 URI，Windows 绝对路径直接用 [java.io.File]。 */
private fun org.gradle.api.Project.resolveUserPath(raw: String): java.io.File {
    val path = raw.trim().replace('\\', '/')
    val windowsAbsolute = path.length >= 3 && path[1] == ':' && path[2] == '/'
    return if (windowsAbsolute || path.startsWith("/")) java.io.File(path) else file(path)
}

private fun org.gradle.api.Project.resolveBundletool(): java.io.File {
    val bundletoolRel = findProperty("aabBundletoolJar") as String? ?: "tools/bundletool-all-1.18.3.jar"
    val bundletool = resolveUserPath(bundletoolRel)
    require(bundletool.isFile) {
        "未找到 bundletool JAR：${bundletool.absolutePath}（下载 https://github.com/google/bundletool/releases 后放到该路径，或设置 aabBundletoolJar）"
    }
    return bundletool
}

private fun org.gradle.api.Project.installAabWithBundletool(variant: String) {
    val bundletool = resolveBundletool()
    val aabFile = layout.buildDirectory.get().asFile.resolve(
        "outputs/bundle/$variant/${project.name}-$variant.aab"
    )
    require(aabFile.isFile) {
        "未找到 $variant AAB：${aabFile.absolutePath}"
    }
    val apksFile = layout.buildDirectory.get().asFile.resolve(
        "intermediates/aab-install/$variant/install.apks"
    ).also { it.parentFile.mkdirs() }

    val buildApksCommand =
        listOf(
            "java",
            "-jar",
            bundletool.absolutePath,
            "build-apks",
            "--bundle",
            aabFile.absolutePath,
            "--output",
            apksFile.absolutePath,
            "--mode",
            "universal",
            "--overwrite"
        )
    logger.lifecycle("[aab-install] ($variant) build-apks: ${aabFile.name} -> ${apksFile.name}")
    runCommand(buildApksCommand)

    val installApksCommand =
        listOf(
            "java",
            "-jar",
            bundletool.absolutePath,
            "install-apks",
            "--apks",
            apksFile.absolutePath
        )
    runCommand(installApksCommand)
    logger.lifecycle("[aab-install] ($variant) AAB 安装完成")

    logger.lifecycle("[aab-install] 启动应用: ${resolveAndroidApplicationId()}")
    runCommand(buildLaunchAppCommand())
}

private fun org.gradle.api.Project.installApkWithAdb(variant: String) {
    val apkFile = findVariantApk(variant)
    val installCmd = listOf("adb", "install", "-r", apkFile.absolutePath)
    logger.lifecycle("[aab-install] ($variant) 安装 APK: ${apkFile.name}")
    runCommand(installCmd)
    logger.lifecycle("[aab-install] ($variant) APK 安装完成")

    logger.lifecycle("[aab-install] 启动应用: ${resolveAndroidApplicationId()}")
    runCommand(buildLaunchAppCommand())
}

tasks.register("installReleaseAab") {
    group = "distribution"
    description = "bundletool 安装 release AAB 并启动"
    dependsOn("resGuardReleaseBundle")
    doLast { project.installAabWithBundletool("release") }
}

tasks.register("installDebugAab") {
    group = "distribution"
    description = "bundletool 安装 debug AAB 并启动"
    dependsOn("resGuardDebugBundle")
    doLast { project.installAabWithBundletool("debug") }
}

tasks.register("installReleaseApk") {
    group = "distribution"
    description = "adb 安装 release APK 并启动"
    dependsOn("resGuardReleaseApk")
    doLast { project.installApkWithAdb("release") }
}

tasks.register("installDebugApk") {
    group = "distribution"
    description = "adb 安装 debug APK 并启动"
    dependsOn("resGuardDebugApk")
    doLast { project.installApkWithAdb("debug") }
}

afterEvaluate {
    val autoInstall =
        (findProperty("autoInstall") as String?)?.equals("true", ignoreCase = true) == true
    if (autoInstall) {
        tasks.named("resGuardReleaseBundle").configure { finalizedBy("installReleaseAab") }
        tasks.named("resGuardReleaseApk").configure { finalizedBy("installReleaseApk") }
        tasks.named("resGuardDebugBundle").configure { finalizedBy("installDebugAab") }
        tasks.named("resGuardDebugApk").configure { finalizedBy("installDebugApk") }
        logger.lifecycle("[aab-install] 已开启 autoInstall：debug/release 的 AAB、APK 产出后将自动安装并启动")
    }
}
