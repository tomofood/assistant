package com.example.assistant.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.example.assistant.mail.ImapCredentials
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

/** 凭据存储的纯 JVM 单测：DataStore 用内存实现，AEAD 用异或替身。 */
class ImapCredentialStoreTest {
  private val dataStore = InMemoryPreferencesDataStore()
  private val store = EncryptedImapCredentialStore(dataStore, XorCipher())

  private val credentials = ImapCredentials(user = "user@example.com", authCode = "unit-test-auth-code")

  @Test
  fun `未保存时读取为空`() = runTest { assertNull(store.read()) }

  @Test
  fun `保存后能读回同一凭据`() =
    runTest {
      store.save(credentials)

      assertEquals(credentials, store.read())
    }

  @Test
  fun `DataStore 里不出现明文`() =
    runTest {
      store.save(credentials)

      val stored = dataStore.data.first().asMap().values.filterIsInstance<String>().joinToString("\n")
      assertTrue(stored.isNotEmpty())
      assertFalse(stored.contains(credentials.user))
      assertFalse(stored.contains(credentials.authCode))
    }

  @Test
  fun `清除后读取为空`() =
    runTest {
      store.save(credentials)

      store.clear()

      assertNull(store.read())
    }

  @Test
  fun `坏密文读取抛 CredentialUnreadableException`() =
    runTest {
      store.save(credentials)
      val broken = EncryptedImapCredentialStore(dataStore, ThrowingCipher())

      var thrown: Throwable? = null
      try {
        broken.read()
      } catch (error: Throwable) {
        thrown = error
      }

      assertTrue(thrown is CredentialUnreadableException)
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

  private class ThrowingCipher : SecretCipher {
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
      error("not used")

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
      error("bad tag")
  }

  private class XorCipher : SecretCipher {
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
      ByteArray(plaintext.size) { index -> (plaintext[index].toInt() xor 0x5a).toByte() }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray = encrypt(ciphertext, associatedData)
  }
}
