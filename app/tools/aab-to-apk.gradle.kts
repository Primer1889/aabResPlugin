/**
 * 把本次构建产出的 AAB 转成 universal APK。
 *
 * 由 app/build.gradle.kts 的 buildFinished 调用 [extra] 里的 convertAabToApk。
 * 只处理 AGP 的 bundle<Variant>，以及 resGuard 的 resGuard<Variant>Bundle / resGuardBundle<Variant>。
 * bundletool 固定用项目根目录下的 app/tools/bundletool-all-1.18.3.jar。
 */

import java.util.zip.ZipFile

/** 只看本次启动的任务。任务图里的 bundleReleaseResources 这类中间任务不是 AAB 产物。 */
private fun org.gradle.api.Project.scheduledTaskNames(): List<String> =
    gradle.startParameter.taskNames

/**
 * bundleRelease → release
 * resGuardReleaseBundle / resGuardBundleRelease → release
 * bundleFreeRelease → freeRelease
 * bundleReleaseResources 不是 bundle 任务，返回 null。
 */
private fun aabVariantOf(taskName: String): String? {
    val leaf = taskName.substringAfterLast(':')
    val raw = when {
        leaf.startsWith("bundle") && leaf.length > "bundle".length && !isBundleHelperTask(leaf) ->
            leaf.removePrefix("bundle")
        leaf.startsWith("resGuard") && leaf.endsWith("Bundle") ->
            leaf.removePrefix("resGuard").removeSuffix("Bundle")
        leaf.startsWith("resGuardBundle") ->
            leaf.removePrefix("resGuardBundle")
        else -> return null
    }
    if (raw.isEmpty()) return null
    return raw.replaceFirstChar { it.lowercase() }
}

/** AGP 会生成 bundleReleaseResources 等辅助任务，名字比真正的 bundle<Variant> 更长。 */
private fun isBundleHelperTask(leaf: String): Boolean =
    listOf("Resources", "Classes", "Jar", "Jni", "Assets", "ArtProfile", "LintModel")
        .any { leaf.endsWith(it) }

/** freeRelease → free-release，对应 app-free-release.aab。 */
private fun variantFileSuffix(variant: String): String =
    variant.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

private fun org.gradle.api.Project.resolveBundletoolJar(): java.io.File {
    val bundletool = rootProject.file("app/tools/bundletool-all-1.18.3.jar")
    require(bundletool.isFile) {
        "未找到 bundletool JAR：${bundletool.absolutePath}"
    }
    return bundletool
}

private fun org.gradle.api.Project.findVariantAab(variant: String): java.io.File {
    val dir = layout.buildDirectory.get().asFile.resolve("outputs/bundle/$variant")
    val suffix = variantFileSuffix(variant)
    val conventional = dir.resolve("${project.name}-$suffix.aab")
    if (conventional.isFile) return conventional
    val aabs = dir.listFiles { f -> f.isFile && f.name.endsWith(".aab") }?.sortedBy { it.name }.orEmpty()
    require(aabs.isNotEmpty()) {
        "未找到 $variant AAB：${conventional.absolutePath}"
    }
    if (aabs.size > 1) {
        logger.lifecycle("[aab-to-apk] $variant 目录下多个 AAB，使用：${aabs.first().name}")
    }
    return aabs.first()
}

/**
 * 在当前线程把子进程的标准输出读到结束，再 waitFor。
 * 读到 EOF 说明进程已经退出，耗时算到这里为止。
 */
private fun org.gradle.api.Project.runCommand(command: List<String>) {
    logger.lifecycle("[aab-to-apk] 执行命令: ${command.joinToString(" ")}")
    val process = ProcessBuilder(command)
        .redirectErrorStream(true)
        .start()
    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
        while (true) {
            val line = reader.readLine() ?: break
            logger.lifecycle(line)
        }
    }
    val code = process.waitFor()
    require(code == 0) { "[aab-to-apk] 命令失败，退出码: $code" }
}

private fun extractUniversalApk(apks: java.io.File, apkOut: java.io.File) {
    ZipFile(apks).use { zip ->
        val entry = zip.getEntry("universal.apk")
            ?: error("[aab-to-apk] 产物里没有 universal.apk：${apks.absolutePath}")
        apkOut.parentFile?.mkdirs()
        zip.getInputStream(entry).use { input ->
            apkOut.outputStream().use { output -> input.copyTo(output) }
        }
    }
}

private fun org.gradle.api.Project.convertVariantAabToApk(variant: String) {
    val bundletool = resolveBundletoolJar()
    val aabFile = findVariantAab(variant)
    val apksFile = layout.buildDirectory.get().asFile.resolve(
        "intermediates/aab-to-apk/$variant/universal.apks"
    ).also { it.parentFile?.mkdirs() }
    val apkFile = aabFile.parentFile.resolve(aabFile.nameWithoutExtension + ".apk")

    val command = mutableListOf(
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
    val debugKeystore = java.io.File(System.getProperty("user.home"), ".android/debug.keystore")
    if (debugKeystore.isFile) {
        command += listOf(
            "--ks",
            debugKeystore.absolutePath,
            "--ks-pass=pass:android",
            "--ks-key-alias=androiddebugkey",
            "--key-pass=pass:android"
        )
    }

    logger.lifecycle("[aab-to-apk] ($variant) ${aabFile.name} -> ${apkFile.name}")
    val started = System.nanoTime()
    runCommand(command)
    extractUniversalApk(apksFile, apkFile)
    val elapsed = formatElapsed(System.nanoTime() - started)
    logger.lifecycle("[aab-to-apk] ($variant) 转换耗时 $elapsed，已生成 ${apkFile.absolutePath}")
}

private fun formatElapsed(nanos: Long): String {
    val ms = nanos / 1_000_000
    val seconds = ms / 1000
    val fraction = (ms % 1000).toString().padStart(3, '0')
    return "${seconds}.${fraction}s"
}

private fun org.gradle.api.Project.convertScheduledAabsToApk() {
    val variants = scheduledTaskNames().mapNotNull(::aabVariantOf).distinct()
    if (variants.isEmpty()) return
    logger.lifecycle("[aab-to-apk] 本次为 AAB 打包，转换变体：${variants.joinToString()}")
    variants.forEach { convertVariantAabToApk(it) }
}

extra["convertAabToApk"] = Runnable { convertScheduledAabsToApk() }
