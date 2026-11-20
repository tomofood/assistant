package com.example.assistant.mail

import android.util.Log
import com.example.assistant.security.maskEmail
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.Folder
import jakarta.mail.Session
import jakarta.mail.Store
import java.util.Properties
import kotlinx.coroutines.CancellationException
import org.eclipse.angus.mail.imap.IMAPFolder

/**
 * IMAP 会话状态：连接、INBOX 选中、死 socket 重连。
 *
 * `ensureInboxSelected()` 是 FETCH 的唯一入口；重连会清 [inboxSelected]，
 * 避免“登录了但没重新 SELECT”的假就绪。
 */
internal class ImapSession(
  private val credentials: ImapCredentials,
  private val cancellation: ReadCancellation,
  private val retryPolicy: RetryPolicy = RetryPolicy(),
) {
  private var store: Store? = null
  private var folder: IMAPFolder? = null
  private var inboxSelected = false

  suspend fun ensureConnected() {
    cancellation.throwIfCancelled()
    if (isAlive()) return

    close()
    val session = createSession()
    val newStore = session.getStore("imaps")
    try {
      retryOnce {
        newStore.connect(HOST, PORT, credentials.user, credentials.authCode)
      }
    } catch (error: Exception) {
      runCatching { newStore.close() }
      throw error
    }
    store = newStore
    inboxSelected = false
    Log.i(TAG, "connected host=$HOST port=$PORT user=${maskEmail(credentials.user)}")
  }

  suspend fun ensureInboxSelected(): IMAPFolder {
    ensureConnected()
    val current = folder
    if (inboxSelected && current?.isOpen == true) return current

    val newFolder = store!!.getFolder("INBOX") as IMAPFolder
    newFolder.open(Folder.READ_ONLY)
    folder = newFolder
    inboxSelected = true
    return newFolder
  }

  fun close() {
    inboxSelected = false
    runCatching { if (folder?.isOpen == true) folder?.close(false) }
    folder = null
    runCatching { store?.close() }
    store = null
  }

  private fun isAlive(): Boolean {
    val current = store ?: return false
    return runCatching {
      current.isConnected && current.getFolder("INBOX").exists()
    }.getOrDefault(false)
  }

  private suspend fun <T> retryOnce(block: suspend () -> T): T {
    cancellation.throwIfCancelled()
    try {
      return block()
    } catch (cancellationException: CancellationException) {
      throw cancellationException
    } catch (authenticationFailure: AuthenticationFailedException) {
      throw authenticationFailure
    } catch (error: Exception) {
      if (cancellation.isCancelled) throw ReadCancelledException()
      val delay = retryPolicy.delayForAttempt(0)
      Log.w(TAG, "IMAP 操作失败，${delay}ms 后重试一次: ${error.javaClass.simpleName}")
      cancellation.awaitDelay(delay)
      cancellation.throwIfCancelled()
      return try {
        block()
      } catch (cancellationException: CancellationException) {
        throw cancellationException
      } catch (authenticationFailure: AuthenticationFailedException) {
        throw authenticationFailure
      } catch (retryError: Exception) {
        if (cancellation.isCancelled) throw ReadCancelledException() else throw retryError
      }
    }
  }

  private fun createSession(): Session {
    val properties =
      Properties().apply {
        put("mail.store.protocol", "imaps")
        put("mail.imaps.host", HOST)
        put("mail.imaps.port", PORT.toString())
        put("mail.imaps.ssl.enable", "true")
        put("mail.imaps.ssl.checkserveridentity", "true")
        put("mail.imaps.connectiontimeout", "15000")
        put("mail.imaps.timeout", "20000")
      }
    return Session.getInstance(properties)
  }

  private companion object {
    const val TAG = "ImapSession"
    const val HOST = "imap.qq.com"
    const val PORT = 993
  }
}
