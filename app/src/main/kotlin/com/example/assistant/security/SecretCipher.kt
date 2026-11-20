package com.example.assistant.security

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.io.IOException
import java.security.GeneralSecurityException

/** 以 AEAD 保护凭据明文的抽象，便于用内存实现做单测。 */
internal interface SecretCipher {
  fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray

  fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray
}

/**
 * Tink AES-256-GCM 实现。
 *
 * 密钥集由 Android Keystore 主密钥包裹后写入独立 SharedPreferences；
 * 凭据密文则交给 DataStore，两者分开存放。
 */
internal class TinkSecretCipher(context: Context) : SecretCipher {
  private val aead: Aead = createAead(context)

  override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
    aead.encrypt(plaintext, associatedData)

  override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
    aead.decrypt(ciphertext, associatedData)

  private companion object {
    const val KEYSET_NAME = "imap_credentials_keyset"
    const val KEYSET_PREF_FILE = "assistant_credentials_keyset"
    const val MASTER_KEY_URI = "android-keystore://assistant_credentials_master_key"

    init {
      try {
        AeadConfig.register()
      } catch (e: GeneralSecurityException) {
        throw IllegalStateException("注册 Tink AEAD 失败", e)
      }
    }

    fun createAead(context: Context): Aead {
      try {
        val keysetHandle =
          AndroidKeysetManager.Builder()
            .withSharedPref(context, KEYSET_NAME, KEYSET_PREF_FILE)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
        return keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
      } catch (e: GeneralSecurityException) {
        throw IllegalStateException("初始化 IMAP 凭据密钥失败", e)
      } catch (e: IOException) {
        throw IllegalStateException("读取 IMAP 凭据密钥集失败", e)
      }
    }
  }
}
