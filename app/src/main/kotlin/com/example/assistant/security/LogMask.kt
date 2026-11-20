package com.example.assistant.security

/**
 * 日志脱敏工具。
 *
 * 规则：任何日志不得出现完整授权码 / 完整邮箱。
 */
fun maskSecret(secret: String): String =
  when {
    secret.isEmpty() -> ""
    secret.length <= 6 -> "***"
    else -> "${secret.take(2)}***${secret.takeLast(2)}"
  }

fun maskEmail(email: String): String {
  val at = email.indexOf('@')
  if (at <= 0) return maskSecret(email)
  val local = email.substring(0, at)
  val domain = email.substring(at)
  val head = if (local.length <= 1) "*" else local.first().toString()
  return "$head***$domain"
}
