/**
 * AAB 打包完成后可选自动安装到设备（需 bundletool + adb）。
 *
 * 配置（gradle.properties 或命令行 -P）：
 * - aabAutoInstall：true 时，在 resGuardReleaseBundle 完成后执行安装
 * - aabBundletoolJar：bundletool JAR 路径，相对 app 模块目录，默认 tools/bundletool-all.jar
 *
 * 说明：本脚本不引用 AGP 类型，避免独立脚本编译时缺少 com.android 类路径。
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

tasks.register("installReleaseAab") {
    group = "distribution"
    description = "使用 bundletool 将 release AAB 转为 universal APKS 并 adb 安装到设备，安装成功后启动应用"
    dependsOn("resGuardReleaseBundle")

    doLast {
        val bundletoolRel = findProperty("aabBundletoolJar") as String? ?: "tools/bundletool-all-1.18.3.jar"
        val bundletool = file(bundletoolRel)
        require(bundletool.isFile) {
            "未找到 bundletool JAR：${bundletool.absolutePath}（下载 https://github.com/google/bundletool/releases 后放到该路径，或设置 aabBundletoolJar）"
        }

        val aabFile = layout.buildDirectory.get().asFile.resolve(
            "outputs/bundle/release/${project.name}-release.aab"
        )
        require(aabFile.isFile) {
            "未找到 AAB：${aabFile.absolutePath}"
        }

        val apksFile = layout.buildDirectory.get().asFile.resolve(
            "intermediates/aab-install/release/install.apks"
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
        logger.lifecycle("[aab-install] build-apks: ${aabFile.name} -> ${apksFile.name}")
        project.runCommand(buildApksCommand)

        val installApksCommand =
            listOf(
                "java",
                "-jar",
                bundletool.absolutePath,
                "install-apks",
                "--apks",
                apksFile.absolutePath
            )
        project.runCommand(installApksCommand)
        logger.lifecycle("[aab-install] 安装完成")

        val applicationId = project.resolveAndroidApplicationId()
        val launchAppCommand =
            listOf(
                "adb",
                "shell",
                "monkey",
                "-p",
                applicationId,
                "-c",
                "android.intent.category.LAUNCHER",
                "1"
            )
        logger.lifecycle("[aab-install] 启动应用: $applicationId")
        project.runCommand(launchAppCommand)
    }
}

afterEvaluate {
    val enabled =
        (findProperty("aabAutoInstall") as String?)?.equals("true", ignoreCase = true) == true
    if (enabled) {
        tasks.named("resGuardReleaseBundle").configure {
            finalizedBy("installReleaseAab")
        }
        logger.lifecycle("[aab-install] 已开启 aabAutoInstall：release AAB 产出后将自动安装")
    }
}
