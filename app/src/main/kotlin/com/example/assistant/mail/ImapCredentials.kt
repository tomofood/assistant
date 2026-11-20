package com.example.assistant.mail

import kotlinx.serialization.Serializable

/**
 * IMAP 登录凭据。
 *
 * [authCode] 是 QQ 邮箱授权码，不是登录密码；只允许来源是 DataStore + Tink 加密存储，
 * 不得写入日志或明文持久化。
 */
@Serializable
data class ImapCredentials(
  val user: String,
  val authCode: String,
) {
  init {
    require(user.isNotBlank()) { "IMAP 用户为空" }
    require(authCode.isNotBlank()) { "IMAP 授权码为空" }
  }
}
