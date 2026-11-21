package com.example.assistant.share

import android.content.Context
import com.example.assistant.BuildConfig

/** 生产装配：AppID 从 BuildConfig 读，系统面板用 FileProvider 实现。 */
fun shareCoordinator(context: Context): ShareCoordinator =
  ShareCoordinator(
    wechat = WeChatSdkGateway(context, BuildConfig.WECHAT_APP_ID),
    system = AndroidSystemShareLauncher(context),
  )
