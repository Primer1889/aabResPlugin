package com.aabres.rremove.internal

import org.gradle.api.logging.Logger
import java.io.File
import java.security.KeyStore
import java.security.PrivateKey

/** AAB 使用 JAR 签名。这里调用 JDK 自带的 jarsigner，避免依赖 jdk.jartool 模块。 */
internal object JarResigner {

    fun resignInPlace(bundle: File, creds: SigningCredentials, logger: Logger) {
        require(bundle.isFile) { "待签名 AAB 不存在: ${bundle.absolutePath}" }
        require(creds.storeFile.isFile) { "keystore 不存在: ${creds.storeFile.absolutePath}" }
        val sigalg = signatureAlgorithm(creds)
        val command = mutableListOf(
            jarsigner().absolutePath,
            "-sigalg", sigalg,
            "-digestalg", "SHA-256",
            "-keystore", creds.storeFile.absolutePath,
            "-storepass", creds.storePassword,
            "-keypass", creds.keyPassword
        )
        if (!creds.storeType.isNullOrBlank()) {
            command += listOf("-storetype", creds.storeType)
        }
        command += listOf(bundle.absolutePath, creds.keyAlias)

        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val code = process.waitFor()
        if (code != 0) {
            error("jarsigner 失败 (exit=$code): $output")
        }
        logger.lifecycle("[rremove] AAB 已重签: ${bundle.name}")
    }

    private fun signatureAlgorithm(creds: SigningCredentials): String {
        val ks = KeyStore.getInstance(creds.storeType ?: KeyStore.getDefaultType())
        creds.storeFile.inputStream().use { ks.load(it, creds.storePassword.toCharArray()) }
        val key = ks.getKey(creds.keyAlias, creds.keyPassword.toCharArray()) as? PrivateKey
            ?: error("keystore 中未找到别名 ${creds.keyAlias} 对应的私钥")
        return when (key.algorithm.uppercase()) {
            "EC" -> "SHA256withECDSA"
            "DSA" -> "SHA256withDSA"
            else -> "SHA256withRSA"
        }
    }

    private fun jarsigner(): File {
        val home = File(System.getProperty("java.home"))
        val dirs = listOf(File(home, "bin"), home.parentFile?.let { File(it, "bin") })
        val names = listOf("jarsigner.exe", "jarsigner")
        for (dir in dirs) {
            if (dir == null) continue
            for (name in names) {
                val file = File(dir, name)
                if (file.isFile) return file
            }
        }
        error("找不到 jarsigner，无法给 AAB 重新签名")
    }
}
