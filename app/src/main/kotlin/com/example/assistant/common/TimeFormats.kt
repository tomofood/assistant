package com.example.assistant.common

import java.time.format.DateTimeFormatter

/** 文件名与备份时间戳统一格式：yyyyMMdd-HHmmss。 */
object TimeFormats {
  val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
}
