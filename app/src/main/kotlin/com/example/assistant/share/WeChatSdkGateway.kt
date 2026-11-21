package com.example.assistant.share

import android.content.Context
import android.util.Log
import androidx.core.content.FileProvider
import com.tencent.mm.opensdk.modelmsg.SendMessageToWX
import com.tencent.mm.opensdk.modelmsg.WXFileObject
import com.tencent.mm.opensdk.modelmsg.WXMediaMessage
import com.tencent.mm.opensdk.openapi.IWXAPI
import com.tencent.mm.opensdk.openapi.WXAPIFactory
import java.io.File

/**
 * OpenSDK 的真实实现。
 *
 * 文件走 FileProvider 的 `content://` URI（`WXFileObject.filePath`），**不用 `fileData`**：
 * SDK 通过 Bundle 把 fileData 传给微信，Bundle 上限约 1MB；34 张的 ZIP 已约 1.2MB，会跳转失败。
 * 微信读取 `content://` 时由 SDK 带读权限，官方支持这种 FileProvider 方式。25MB 上限由
 * [ShareCoordinator] 先卡住。
 */
class WeChatSdkGateway(
  context: Context,
  override val appId: String,
) : WeChatGateway {
  private val appContext = context.applicationContext

  private val api: IWXAPI by lazy {
    WXAPIFactory.createWXAPI(appContext, appId, false)
  }

  override fun isInstalled(): Boolean = api.isWXAppInstalled

  override fun supportApi(): Int = api.wxAppSupportAPI

  override fun register(): Boolean = api.registerApp(appId)

  override fun sendFile(file: File): Boolean =
    runCatching {
      // 不能用 WXFileObject(fileData)：Bundle 约 1MB 上限，34 张的 ZIP 已超过。
      val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
      val fileObject = WXFileObject().apply { filePath = uri.toString() }
      val message =
        WXMediaMessage().apply {
          title = file.name
          description = "发票压缩包"
          mediaObject = fileObject
        }
      val req =
        SendMessageToWX.Req().apply {
          transaction = "invoice_zip_${System.currentTimeMillis()}"
          this.message = message
          scene = SendMessageToWX.Req.WXSceneSession
        }
      api.sendReq(req)
    }.onFailure {
      Log.w(TAG, "sendReq failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)

  private companion object {
    const val TAG = "WeChatShare"
  }
}
