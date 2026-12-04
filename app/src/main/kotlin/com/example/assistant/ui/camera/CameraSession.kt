package com.example.assistant.ui.camera

import java.time.LocalDate

/**
 * 进程级拍照会话：自定义日期跨 Activity 重建保留，进程被杀后随进程消失。
 *
 * 不写 DataStore；冷启动仍从「今天」开始。
 */
internal object CameraSession {
  var customDate: LocalDate? = null
}
