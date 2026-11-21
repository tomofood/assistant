package com.example.assistant.wxapi

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.example.assistant.BuildConfig
import com.tencent.mm.opensdk.modelbase.BaseReq
import com.tencent.mm.opensdk.modelbase.BaseResp
import com.tencent.mm.opensdk.openapi.IWXAPI
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler
import com.tencent.mm.opensdk.openapi.WXAPIFactory

/**
 * 微信回调页。
 *
 * 微信要求回调 Activity 的类名固定为 `<applicationId>.wxapi.WXEntryActivity`，并在 manifest
 * 中声明 `exported=true`。分享请求被微信受理后，最终结果从这里回来（只记日志，不回写 UI）。
 * AppID 未配置时直接 finish，不创建 SDK 实例。
 */
class WXEntryActivity : Activity(), IWXAPIEventHandler {
  private var api: IWXAPI? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val appId = BuildConfig.WECHAT_APP_ID
    if (appId.isBlank()) {
      finish()
      return
    }
    api = WXAPIFactory.createWXAPI(this, appId, false).also { it.handleIntent(intent, this) }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    api?.handleIntent(intent, this)
  }

  override fun onReq(req: BaseReq) {
    Log.i(TAG, "wx req type=${req.type}")
  }

  override fun onResp(resp: BaseResp) {
    Log.i(
      TAG,
      "wx resp type=${resp.type} errCode=${resp.errCode} errStr=${resp.errStr} " +
        "transaction=${resp.transaction}",
    )
    finish()
  }

  private companion object {
    const val TAG = "WXEntry"
  }
}
