package com.example.assistant.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.example.assistant.security.SecretCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordSettingsStoreTest {
  private val dataStore = InMemoryPreferencesDataStore()
  private val store = EncryptedRecordSettingsStore(dataStore, XorCipher())

  private val settings =
    RecordSettings(
      endpoint = "https://oss.example.com",
      bucket = "bucket",
      prefix = "prefix",
      keyId = "key-id",
      secret = "super-secret-value",
    )

  @Test
  fun `未保存时读取为空`() = runTest { assertNull(store.read()) }

  @Test
  fun `保存后能读回同一配置`() =
    runTest {
      store.save(settings)

      assertEquals(settings, store.read())
    }

  @Test
  fun `DataStore 里不出现 secret 明文`() =
    runTest {
      store.save(settings)

      val stored = dataStore.data.first().asMap().values.filterIsInstance<String>().joinToString("\n")
      assertTrue(stored.contains("oss.example.com"))
      assertFalse(stored.contains(settings.secret))
    }

  @Test
  fun `清除后读取为空`() =
    runTest {
      store.save(settings)

      store.clear()

      assertNull(store.read())
    }

  private class InMemoryPreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow<Preferences>(emptyPreferences())

    override val data: Flow<Preferences> = state.asStateFlow()

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
      val updated = transform(state.value)
      state.value = updated
      return updated
    }
  }

  private class XorCipher : SecretCipher {
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
      ByteArray(plaintext.size) { index -> (plaintext[index].toInt() xor 0x5a).toByte() }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
      encrypt(ciphertext, associatedData)
  }
}
