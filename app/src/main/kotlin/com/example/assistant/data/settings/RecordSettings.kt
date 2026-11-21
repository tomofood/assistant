package com.example.assistant.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.assistant.security.SecretCipher
import com.example.assistant.security.TinkSecretCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 统计/报销共用的 OSS 配置（对应 README 的 `record_settings`）。
 *
 * Endpoint / Bucket / Prefix / KeyId 明文；[secret] 运行时从加密存储解密，不落明文。
 * 本轮只做数据层，不做设置页；工作记录模块后续直接复用同一份存储。
 */
data class RecordSettings(
  val endpoint: String,
  val bucket: String,
  val prefix: String,
  val keyId: String,
  val secret: String,
) {
  val isComplete: Boolean
    get() =
      endpoint.isNotBlank() && bucket.isNotBlank() && keyId.isNotBlank() && secret.isNotBlank()
}

interface RecordSettingsStore {
  suspend fun read(): RecordSettings?

  suspend fun save(settings: RecordSettings)

  suspend fun clear()
}

@Serializable
private data class SettingsFields(
  val endpoint: String = "",
  val bucket: String = "",
  val prefix: String = "",
  val keyId: String = "",
)

/**
 * DataStore 存明文配置 + 密文 Secret；Secret 由 [SecretCipher]（Tink AEAD + Keystore）保护。
 * 与 IMAP 凭据使用不同的 associated data，互不可解。
 */
internal class EncryptedRecordSettingsStore(
  private val dataStore: DataStore<Preferences>,
  private val cipher: SecretCipher,
) : RecordSettingsStore {
  override suspend fun read(): RecordSettings? =
    withContext(Dispatchers.IO) {
      val preferences = dataStore.data.first()
      val fieldsJson = preferences[FIELDS_KEY] ?: return@withContext null
      val sealedSecret = preferences[SECRET_KEY] ?: return@withContext null
      val fields = runCatching { JSON.decodeFromString(SettingsFields.serializer(), fieldsJson) }
        .getOrNull()
        ?: return@withContext null
      val plaintext = runCatching { cipher.decrypt(sealedSecret.hexToBytes(), ASSOCIATED_DATA) }
        .getOrNull()
        ?: return@withContext null
      try {
        RecordSettings(
          endpoint = fields.endpoint,
          bucket = fields.bucket,
          prefix = fields.prefix,
          keyId = fields.keyId,
          secret = plaintext.decodeToString(),
        )
      } finally {
        plaintext.fill(0)
      }
    }

  override suspend fun save(settings: RecordSettings) {
    withContext(Dispatchers.IO) {
      val plaintext = settings.secret.encodeToByteArray()
      try {
        val sealed = cipher.encrypt(plaintext, ASSOCIATED_DATA)
        val fields =
          JSON.encodeToString(
            SettingsFields.serializer(),
            SettingsFields(
              endpoint = settings.endpoint.trim(),
              bucket = settings.bucket.trim(),
              prefix = settings.prefix.trim(),
              keyId = settings.keyId.trim(),
            ),
          )
        dataStore.edit { preferences ->
          preferences[FIELDS_KEY] = fields
          preferences[SECRET_KEY] = sealed.toHex()
        }
      } finally {
        plaintext.fill(0)
      }
    }
  }

  override suspend fun clear() {
    withContext(Dispatchers.IO) {
      dataStore.edit { preferences ->
        preferences.remove(FIELDS_KEY)
        preferences.remove(SECRET_KEY)
      }
    }
  }

  private companion object {
    val FIELDS_KEY = stringPreferencesKey("record_settings_v1")
    val SECRET_KEY = stringPreferencesKey("record_secret_v1")
    val ASSOCIATED_DATA = "assistant.record.settings.secret.v1".encodeToByteArray()
    val JSON = Json { ignoreUnknownKeys = true }
  }
}

private val Context.recordSettingsDataStore by preferencesDataStore(name = "record_settings")

/** 应用进程内共享同一个 DataStore 实例。 */
fun createRecordSettingsStore(context: Context): RecordSettingsStore {
  val appContext = context.applicationContext
  return EncryptedRecordSettingsStore(
    dataStore = appContext.recordSettingsDataStore,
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
  require(length % 2 == 0) { "配置密文格式错误：长度必须为偶数" }
  return ByteArray(length / 2) { index ->
    val high = this[index * 2].digitToInt(radix = 16)
    val low = this[index * 2 + 1].digitToInt(radix = 16)
    ((high shl 4) or low).toByte()
  }
}
