package com.example.assistant.share

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference

/**
 * 当前处于前台的 Activity。
 *
 * 系统分享面板必须从 Activity 启动（且不加 `FLAG_ACTIVITY_NEW_TASK`），
 * 这样面板与目标应用都落在本 App 的任务栈之上，用户分享完按返回就回到本页；
 * 从 application context 启动会另开一个任务，返回直接落到桌面。
 *
 * 六个模块共用同一个入口，所以在这里统一持有，而不是每个 ViewModel 各传一份。
 */
object CurrentActivity {
  private var ref: WeakReference<Activity>? = null

  fun register(application: Application) {
    application.registerActivityLifecycleCallbacks(
      object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
          ref = WeakReference(activity)
        }

        override fun onActivityDestroyed(activity: Activity) {
          if (ref?.get() === activity) ref = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
      }
    )
  }

  fun get(): Activity? =
    ref?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
}
