package com.example.assistant.share

import android.content.Context

/** 生产装配：系统面板用 FileProvider 实现。 */
fun shareCoordinator(context: Context): ShareCoordinator =
  ShareCoordinator(system = AndroidSystemShareLauncher(context))
