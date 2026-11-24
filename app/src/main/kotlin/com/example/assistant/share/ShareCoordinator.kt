package com.example.assistant.share

import java.io.File

/**
 * 一次分享的结果。
 *
 * @property accepted 系统 chooser 是否成功拉起。
 * @property reason 失败原因；成功时为 null。
 * @property message 可直接展示给用户的文案，失败从不静默。
 */
data class ShareOutcome(
  val accepted: Boolean,
  val reason: String?,
  val message: String,
)

/** 系统分享面板的抽象；fun interface 便于单测直接传 lambda。 */
fun interface SystemShareLauncher {
  /** 拉起 ACTION_SEND chooser；返回是否成功。 */
  fun launch(file: File, mime: String, chooserTitle: String): Boolean
}

/**
 * 分享编排：只用系统分享面板（`Intent.ACTION_SEND`）。
 *
 * 2026-11-22 定稿：不再接入微信 OpenSDK 通道，也不读取/配置 AppID。
 * 微信仍会出现在系统面板的应用列表里，由用户自己选择；这样不依赖 AppID 与签名登记，
 * 也不受微信文件消息 25MB 上限的约束。发票 ZIP 与工作记录 xlsx 走同一个入口。
 */
class ShareCoordinator(private val system: SystemShareLauncher) {
  fun share(
    file: File,
    mime: String = "application/zip",
    chooserTitle: String = "分享发票压缩包",
  ): ShareOutcome {
    val launched = system.launch(file, mime, chooserTitle)
    return if (launched) {
      ShareOutcome(
        accepted = true,
        reason = null,
        message = "已打开系统分享：${file.name}",
      )
    } else {
      ShareOutcome(
        accepted = false,
        reason = "系统分享未能拉起",
        message = "分享失败：系统分享不可用",
      )
    }
  }
}
