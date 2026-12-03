package com.aabres.rremove.internal

import com.android.apksig.ApkSigner
import org.gradle.api.logging.Logger
import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

internal data class SigningCredentials(
    val storeFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
    val storeType: String? = null,
    val enableV1: Boolean = true,
    val enableV2: Boolean = true,
    val enableV3: Boolean = true
)

/** 改过 dex 之后用 apksig 重新生成 APK 签名。 */
internal object ApkResigner {

    fun resignInPlace(apk: File, creds: SigningCredentials, logger: Logger) {
        require(apk.isFile) { "待签名 APK 不存在: ${apk.absolutePath}" }
        require(creds.storeFile.isFile) { "keystore 不存在: ${creds.storeFile.absolutePath}" }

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

        val signerConfig = ApkSigner.SignerConfig.Builder("rremove", key, chain).build()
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
                "[rremove] APK 已重签: ${apk.name} (v1=${creds.enableV1}, v2=${creds.enableV2}, v3=${creds.enableV3})"
            )
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
