package com.example.assistant.security

/** 已保存的 IMAP 凭据无法解密或反序列化，需要用户重新填写。 */
class CredentialUnreadableException(cause: Throwable) :
  Exception("IMAP 凭据无法解密，请重新填写", cause)
