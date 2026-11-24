package com.example.assistant.mail

import jakarta.mail.AuthenticationFailedException
import jakarta.mail.Session
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Properties
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 设置页保存 IMAP 前的服务器校验；先连上再写密钥库。 */
fun interface ImapValidator {
  suspend fun validate(user: String, authCode: String): Result<Unit>
}

/**
 * 用与扫描器相同的 imaps 993 参数做一次真实登录。
 *
 * 失败只返回可展示的中文原因；日志与异常里都不带授权码。
 */
class ImapCredentialValidator(
  private val host: String = HOST,
  private val port: Int = PORT,
) : ImapValidator {
  override suspend fun validate(user: String, authCode: String): Result<Unit> =
    withContext(Dispatchers.IO) {
      try {
        val properties =
          Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", host)
            put("mail.imaps.port", port.toString())
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.connectiontimeout", "15000")
            put("mail.imaps.timeout", "20000")
          }
        val store = Session.getInstance(properties).getStore("imaps")
        try {
          store.connect(host, port, user.trim(), authCode)
        } finally {
          runCatching { store.close() }
        }
        Result.success(Unit)
      } catch (error: AuthenticationFailedException) {
        Result.failure(IllegalStateException("邮箱或授权码不正确"))
      } catch (error: UnknownHostException) {
        Result.failure(IllegalStateException("无法解析 $host，请检查网络"))
      } catch (error: ConnectException) {
        Result.failure(IllegalStateException("无法连接 $host:$port，端口可能被网络屏蔽"))
      } catch (error: SocketTimeoutException) {
        Result.failure(IllegalStateException("连接 $host:$port 超时，请检查网络或代理"))
      } catch (error: SSLException) {
        Result.failure(
          IllegalStateException("TLS 握手失败：${error.message ?: error.javaClass.simpleName}"),
        )
      } catch (error: Exception) {
        Result.failure(
          IllegalStateException("连接 $host:$port 失败：${describe(error)}"),
        )
      }
    }

  /** 混淆后 simpleName 可能只剩一个字母，优先展示不参与混淆的 message。 */
  private fun describe(error: Exception): String =
    error.message?.takeIf { it.isNotBlank() }
      ?: error.javaClass.simpleName.ifBlank { error.javaClass.name }

  private companion object {
    const val HOST = "imap.qq.com"
    const val PORT = 993
  }
}
