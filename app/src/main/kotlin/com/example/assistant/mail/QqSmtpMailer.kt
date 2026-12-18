package com.example.assistant.mail

import android.util.Log
import com.example.assistant.security.maskEmail
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.Session
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Properties
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 发送一张本地发票；抽成接口便于 ViewModel 单测注入假实现。 */
fun interface LocalInvoiceMailer {
  suspend fun send(credentials: ImapCredentials, mail: LocalInvoiceMail): MailSendOutcome
}

/**
 * 用同一个 QQ 邮箱和授权码，经 smtp.qq.com:465 隐式 TLS 把发票发给自己。
 *
 * 不回落明文/其他端口；认证失败不算可重试，连接阶段失败明确未发出可重试，
 * 连接成功后的发送异常归为“结果未知”，交给用户先扫描邮箱确认。
 */
class QqSmtpMailer(
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LocalInvoiceMailer {
  override suspend fun send(
    credentials: ImapCredentials,
    mail: LocalInvoiceMail,
  ): MailSendOutcome =
    withContext(ioDispatcher) {
      val session = Session.getInstance(smtpProperties())
      val message =
        try {
          LocalInvoiceMailBuilder.createMessage(session, credentials.user, mail)
        } catch (error: Exception) {
          Log.w(
            TAG,
            "build failed to=${maskEmail(credentials.user)} invoice=${mail.invoiceFileName}: " +
              "${error.javaClass.simpleName}",
          )
          return@withContext MailSendOutcome.Failed(
            reason = "邮件构造失败：${error.message ?: error.javaClass.simpleName}",
            retryable = false,
          )
        }

      val transport = session.getTransport("smtp")
      try {
        try {
          transport.connect(HOST, PORT, credentials.user, credentials.authCode)
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: AuthenticationFailedException) {
          Log.w(TAG, "auth failed to=${maskEmail(credentials.user)}")
          return@withContext MailSendOutcome.Failed(
            reason = "QQ 邮箱认证失败：请确认授权码正确，并已开启 SMTP 服务",
            retryable = false,
          )
        } catch (error: Exception) {
          Log.w(TAG, "connect failed to=${maskEmail(credentials.user)}: ${error.javaClass.simpleName}")
          return@withContext MailSendOutcome.Failed(
            reason = connectFailureReason(error),
            retryable = true,
          )
        }

        try {
          transport.sendMessage(message, message.allRecipients)
          Log.i(TAG, "sent to=${maskEmail(credentials.user)} invoice=${mail.invoiceFileName}")
          MailSendOutcome.Sent
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          // 已连上 SMTP 后中断：服务器可能已经接收 DATA，不能自动重发造成重复邮件。
          Log.w(TAG, "send unknown to=${maskEmail(credentials.user)}: ${error.javaClass.simpleName}")
          MailSendOutcome.Unknown(
            "发送过程中连接中断，邮件可能已发出；请先扫描邮箱确认，不要直接重发"
          )
        }
      } finally {
        runCatching { transport.close() }
      }
    }

  private fun connectFailureReason(error: Exception): String =
    when (error) {
      is UnknownHostException -> "无法解析 $HOST，请检查网络"
      is ConnectException -> "无法连接 $HOST:$PORT，端口可能被网络屏蔽"
      is SocketTimeoutException -> "连接 $HOST:$PORT 超时，请检查网络或代理"
      is SSLException -> "TLS 握手失败：${error.message ?: error.javaClass.simpleName}"
      else ->
        "连接 $HOST:$PORT 失败：" +
          (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
    }

  companion object {
    const val TAG = "QqSmtpMailer"
    const val HOST = "smtp.qq.com"
    const val PORT = 465

    /** 只连 QQ SMTP 的隐式 TLS 端口，并强制校验证书主机名。 */
    internal fun smtpProperties(): Properties =
      Properties().apply {
        put("mail.transport.protocol", "smtp")
        put("mail.smtp.host", HOST)
        put("mail.smtp.port", PORT.toString())
        put("mail.smtp.auth", "true")
        put("mail.smtp.ssl.enable", "true")
        put("mail.smtp.ssl.checkserveridentity", "true")
        put("mail.smtp.connectiontimeout", "15000")
        put("mail.smtp.timeout", "30000")
        put("mail.smtp.writetimeout", "60000")
      }
  }
}
