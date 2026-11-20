package com.example.assistant.invoice

import java.io.File
import java.security.MessageDigest

private const val HEX = "0123456789abcdef"

/** 文件字节的 SHA-256 前 16 位十六进制。 */
internal fun File.sha256Prefix16(): String {
  val digest = MessageDigest.getInstance("SHA-256")
  inputStream().use { input ->
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      if (read == 0) continue
      digest.update(buffer, 0, read)
    }
  }
  val bytes = digest.digest()
  val out = CharArray(16)
  for (index in 0 until 8) {
    val value = bytes[index].toInt() and 0xff
    out[index * 2] = HEX[value ushr 4]
    out[index * 2 + 1] = HEX[value and 0x0f]
  }
  return String(out)
}
