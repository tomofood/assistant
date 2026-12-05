package com.example.assistant.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.assistant.mail.ImapCredentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** 只负责 IMAP 凭据的加密读写，不关心 UI 与网络。 */
internal interface ImapCredentialStore {
  suspend fun read(): ImapCredentials?

  suspend fun save(credentials: ImapCredentials)

  suspend fun clear()
}

/**
 * DataStore 只保存密文；明文由 [SecretCipher] 用 AEAD 加解密。
 *
 * 密文以十六进制字符串写入 Preferences，避免依赖 Android Base64，
 * 也便于在 JVM 单测里用内存 DataStore 验证。
 */
internal class EncryptedImapCredentialStore(
  private val dataStore: DataStore<Preferences>,
  private val cipher: SecretCipher,
) : ImapCredentialStore {
  override suspend fun read(): ImapCredentials? =
    withContext(Dispatchers.IO) {
      val sealed = dataStore.data.first()[CREDENTIALS_KEY] ?: return@withContext null
      try {
        val plaintext = cipher.decrypt(sealed.hexToBytes(), ASSOCIATED_DATA)
        try {
          JSON.decodeFromString(ImapCredentials.serializer(), plaintext.decodeToString())
        } finally {
          plaintext.fill(0)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        throw CredentialUnreadableException(error)
      }
    }

  override suspend fun save(credentials: ImapCredentials) {
    withContext(Dispatchers.IO) {
      val plaintext = JSON.encodeToString(ImapCredentials.serializer(), credentials).encodeToByteArray()
      try {
        val sealed = cipher.encrypt(plaintext, ASSOCIATED_DATA)
        dataStore.edit { preferences -> preferences[CREDENTIALS_KEY] = sealed.toHex() }
      } finally {
        plaintext.fill(0)
      }
    }
  }

  override suspend fun clear() {
    withContext(Dispatchers.IO) {
      dataStore.edit { preferences -> preferences.remove(CREDENTIALS_KEY) }
    }
  }

  private companion object {
    val CREDENTIALS_KEY = stringPreferencesKey("imap_credentials_v1")
    val ASSOCIATED_DATA = "assistant.imap.credentials.v1".encodeToByteArray()
    val JSON = Json { ignoreUnknownKeys = true }
  }
}

private val Context.imapCredentialDataStore by preferencesDataStore(name = "imap_credentials")

/** 应用进程内共享同一个 DataStore 实例。 */
internal fun createImapCredentialStore(context: Context): ImapCredentialStore {
  val appContext = context.applicationContext
  return EncryptedImapCredentialStore(
    dataStore = appContext.imapCredentialDataStore,
    cipher = TinkSecretCipher(appContext),
  )
}

private const val HEX_DIGITS = "0123456789abcdef"

private fun ByteArray.toHex(): String {
  val out = CharArray(size * 2)
  forEachIndexed { index, byte ->
    val value = byte.toInt() and 0xff
    out[index * 2] = HEX_DIGITS[value ushr 4]
    out[index * 2 + 1] = HEX_DIGITS[value and 0x0f]
  }
  return String(out)
}

private fun String.hexToBytes(): ByteArray {
  require(length % 2 == 0) { "凭据密文格式错误：长度必须为偶数" }
  return ByteArray(length / 2) { index ->
    val high = this[index * 2].digitToInt(radix = 16)
    val low = this[index * 2 + 1].digitToInt(radix = 16)
    ((high shl 4) or low).toByte()
  }
}
