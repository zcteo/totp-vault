package io.github.zcteo.totpvault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 主加密 key 存放在 AndroidKeyStore（安卓加密区）中，不可导出。
 * 优先生成在 StrongBox（独立安全芯片），设备不支持时回退 TEE。
 */
object MasterKey {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "totp_vault_master"
    const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized
    fun getOrCreate(): SecretKey {
        existingKey()?.let { return it }
        try {
            return generate(strongBox = true)
        } catch (_: Exception) {
            // StrongBox 不可用时回退到 TEE
        }
        existingKey()?.let { return it }
        return generate(strongBox = false)
    }

    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .apply { if (strongBox) setIsStrongBoxBacked(true) }
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
