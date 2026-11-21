package com.example.assistant.share

import java.io.File

/** 分享通道。 */
enum class ShareChannel {
  /** 微信会话（SendMessageToWX.Req + WXSceneSession）。 */
  WECHAT_SESSION,

  /** 系统分享面板（Intent.ACTION_SEND）。 */
  SYSTEM,
}

/**
 * 一次分享的结果。
 *
 * @property channel 实际使用的通道。
 * @property accepted 请求是否被该通道受理（微信 sendReq=true，或系统 chooser 成功拉起）。
 * @property reason 微信通道不可用的原因；走微信成功时为 null。
 * @property message 可直接展示给用户的文案，回退从不静默。
 */
data class ShareOutcome(
  val channel: ShareChannel,
  val accepted: Boolean,
  val reason: String?,
  val message: String,
) {
  val usedFallback: Boolean
    get() = reason != null
}

/** 微信 SDK 的最小抽象，便于 JVM 单测替换。 */
interface WeChatGateway {
  val appId: String

  fun isInstalled(): Boolean

  fun supportApi(): Int

  fun register(): Boolean

  /** 把文件交给微信；返回 sendReq 的结果。 */
  fun sendFile(file: File): Boolean
}

/** 系统分享面板的抽象。 */
interface SystemShareLauncher {
  /** 拉起 ACTION_SEND chooser；返回是否成功。 */
  fun launch(file: File, mime: String): Boolean
}

/**
 * 分享编排：优先微信会话，任一前置条件不满足或 sendReq 返回 false 就回退系统面板。
 *
 * 回退条件（README §4.7）：
 * - ZIP > 25MB：微信文件消息上限，直接走系统；
 * - AppID 未配置 / 微信未安装 / 版本过低 / registerApp 失败 / sendReq=false；
 * - 回退原因写进 [ShareOutcome.reason] 与 [ShareOutcome.message]，**不静默吞掉**。
 */
class ShareCoordinator(
  private val wechat: WeChatGateway,
  private val system: SystemShareLauncher,
  private val maxWechatBytes: Long = MAX_WECHAT_BYTES,
) {
  fun share(file: File, mime: String = "application/zip"): ShareOutcome {
    val wechatFailure =
      when {
        wechat.appId.isBlank() -> "AppID 未配置"
        file.length() > maxWechatBytes -> "ZIP 超过 ${maxWechatBytes / (1024 * 1024)}MB"
        !wechat.isInstalled() -> "微信未安装"
        wechat.supportApi() < MIN_WECHAT_SUPPORT_API -> "微信版本过低"
        !wechat.register() -> "registerApi 失败"
        !wechat.sendFile(file) -> "微信未受理分享请求"
        else -> null
      }

    if (wechatFailure == null) {
      return ShareOutcome(
        channel = ShareChannel.WECHAT_SESSION,
        accepted = true,
        reason = null,
        message = "已交给微信会话：${file.name}",
      )
    }

    val launched = system.launch(file, mime)
    return if (launched) {
      ShareOutcome(
        channel = ShareChannel.SYSTEM,
        accepted = true,
        reason = wechatFailure,
        message = "微信通道不可用（$wechatFailure），已打开系统分享",
      )
    } else {
      ShareOutcome(
        channel = ShareChannel.SYSTEM,
        accepted = false,
        reason = "$wechatFailure；系统分享也未能拉起",
        message = "分享失败：$wechatFailure，系统分享也不可用",
      )
    }
  }

  companion object {
    /** 微信文件消息上限 25MB；超过直接走系统面板。 */
    const val MAX_WECHAT_BYTES = 25L * 1024 * 1024

    /** OpenSDK 的 `Build.PAY_SUPPORTED_SDK_INT`（微信 6.2.0）；低于它视为版本过旧。 */
    const val MIN_WECHAT_SUPPORT_API = 0x21020001
  }
}
