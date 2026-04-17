package com.aabres.resguard.internal

import com.android.apksig.ApkSigner
import org.gradle.api.logging.Logger
import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

/**
 * 在 APK 资源混淆完成后重新签名。
 *
 * 混淆修改了 ZIP 内 res 目录下的条目名，会同时破坏：
 * - V1 签名：META-INF/MANIFEST.MF 里记录的文件 SHA-256 指向旧路径；
 * - V2/V3 签名：APK Signing Block 对整个 ZIP 做了摘要。
 *
 * 使用 Android 官方 apksig 库统一重新生成签名。apksig 会自动丢弃旧的 META-INF 签名条目。
 */
internal object ApkResigner {

    data class SigningCredentials(
        val storeFile: File,
        val storePassword: String,
        val keyAlias: String,
        val keyPassword: String,
        val storeType: String? = null,
        val enableV1: Boolean = true,
        val enableV2: Boolean = true,
        val enableV3: Boolean = true
    )

    /**
     * 就地重签：读取 [apk] 所在目录下生成临时文件签名后覆盖回原位置。
     */
    fun resignInPlace(apk: File, creds: SigningCredentials, logger: Logger) {
        require(apk.exists()) { "待签名 APK 不存在: ${apk.absolutePath}" }
        require(creds.storeFile.exists()) {
            "keystore 不存在: ${creds.storeFile.absolutePath}"
        }

        val ks = KeyStore.getInstance(creds.storeType ?: KeyStore.getDefaultType())
        creds.storeFile.inputStream().use { input ->
            ks.load(input, creds.storePassword.toCharArray())
        }
        val key = ks.getKey(creds.keyAlias, creds.keyPassword.toCharArray()) as? PrivateKey
            ?: error("keystore 中未找到别名 ${creds.keyAlias} 对应的私钥")
        val chain = ks.getCertificateChain(creds.keyAlias)
            ?.map { it as X509Certificate }
            ?.takeIf { it.isNotEmpty() }
            ?: error("keystore 中未找到别名 ${creds.keyAlias} 的证书链")

        val signerConfig = ApkSigner.SignerConfig.Builder("resguard", key, chain).build()
        val tmp = File(apk.parentFile, apk.nameWithoutExtension + ".__resigning__.apk")
        if (tmp.exists()) tmp.delete()

        try {
            ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(apk)
                .setOutputApk(tmp)
                .setV1SigningEnabled(creds.enableV1)
                .setV2SigningEnabled(creds.enableV2)
                .setV3SigningEnabled(creds.enableV3)
                .build()
                .sign()

            if (!apk.delete() || !tmp.renameTo(apk)) {
                tmp.copyTo(apk, overwrite = true)
                tmp.delete()
            }
            logger.lifecycle(
                "[ResGuard] APK 已重签: ${apk.name} (v1=${creds.enableV1}, v2=${creds.enableV2}, v3=${creds.enableV3})"
            )
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
