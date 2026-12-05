package com.example.assistant.ui.camera

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.camera.CameraSettingsStore
import com.example.assistant.common.runCatchingCancellable
import com.example.assistant.camera.GeoPoint
import com.example.assistant.camera.LocationProvider
import com.example.assistant.camera.WatermarkPainter
import com.example.assistant.camera.WatermarkSettings
import com.example.assistant.camera.createCameraSettingsStore
import com.example.assistant.common.TimeFormats
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.share.ShareOutcome
import com.example.assistant.share.shareCoordinator
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 现场拍照页状态。 */
data class CameraUiState(
  val settings: WatermarkSettings = WatermarkSettings(),
  val point: GeoPoint? = null,
  val locating: Boolean = false,
  /** 已烧好水印、等待确认分享的成品。 */
  val captured: File? = null,
  val processing: Boolean = false,
  val message: String? = null,
  val settingsOpen: Boolean = false,
  val lensFacing: Int = CameraSelector.LENS_FACING_BACK,
)

/**
 * 现场拍照的编排：水印配置 → 拍照 → 烧水印 → 预览 → 分享。
 *
 * 相机预览/拍照由 [CameraScreen] 里的 CameraX 负责；这里只处理文件与状态，
 * 方便把「水印校验、合成、分享结果」单独测。
 */
class CameraViewModel(
  private val appContext: Context,
  private val store: CameraSettingsStore,
  private val locationProvider: LocationProvider,
  private val shareCoordinator: ShareCoordinator,
  private val today: () -> LocalDate = { LocalDate.now() },
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val photosDir = File(appContext.filesDir, "photos")

  /** 分享面板已拉起，等本页从分享/目标应用回来时清空预览、回到取景。 */
  private var pendingReturnToCamera = false

  /** 本页确已被分享面板盖住过；避免把普通 ON_PAUSE/ON_RESUME 误当成分享结束。 */
  private var leftForShare = false

  private val _state =
    MutableStateFlow(CameraUiState(settings = WatermarkSettings(date = CameraSession.customDate)))
  val state: StateFlow<CameraUiState> = _state.asStateFlow()

  init {
    viewModelScope.launch {
      store.settings.collect { settings ->
        // 日期只活在 ViewModel 里：DataStore 每次发射都不带日期，不能把本次手选的日期冲掉。
        _state.update { current ->
          current.copy(settings = settings.copy(date = current.settings.date))
        }
      }
    }
    locate()
  }

  // ------------------------------------------------------------------ 设置

  fun openSettings() {
    _state.update { it.copy(settingsOpen = true) }
  }

  /** 取消设置：不保存草稿。 */
  fun dismissSettings() {
    _state.update { it.copy(settingsOpen = false) }
  }

  /** 关闭设置并落盘；校验不通过也允许关闭，拍照时再拦。 */
  fun closeSettings(settings: WatermarkSettings = _state.value.settings) {
    CameraSession.customDate = settings.date
    _state.update { it.copy(settingsOpen = false, settings = settings) }
    viewModelScope.launch {
      runCatchingCancellable { store.save(settings) }
        .onFailure { Log.w(TAG, "save settings failed: ${it.javaClass.simpleName}: ${it.message}") }
    }
  }

  // ------------------------------------------------------------------ 定位

  fun locate() {
    if (_state.value.locating) return
    if (!locationProvider.hasPermission()) return
    _state.update { it.copy(locating = true) }
    viewModelScope.launch {
      val point = runCatchingCancellable { locationProvider.current() }.getOrNull()
      _state.update { it.copy(point = point, locating = false) }
    }
  }

  // ------------------------------------------------------------------ 拍照

  /** 拍照前校验；返回非 null 时 UI 直接提示，不启动快门。 */
  fun captureBlocked(): String? = _state.value.settings.validate()

  /** CameraX 的目标文件；拍完由 [onCaptured] 烧水印后删掉原图。 */
  fun newCaptureFile(): File {
    photosDir.mkdirs()
    return File(photosDir, "capture-${TimeFormats.FILE_STAMP.format(LocalDateTime.now())}.jpg")
  }

  fun onCaptured(raw: File) {
    val settings = _state.value.settings
    val error = settings.validate()
    if (error != null) {
      raw.delete()
      _state.update { it.copy(message = error) }
      return
    }
    _state.update { it.copy(processing = true) }
    viewModelScope.launch {
      val content = settings.content(_state.value.point, today())
      val target = File(photosDir, "现场拍照-${TimeFormats.FILE_STAMP.format(LocalDateTime.now())}.jpg")
      val ok =
        withContext(ioDispatcher) {
          WatermarkPainter.paint(raw, target, content, settings)
        }
      raw.delete()
      if (ok) {
        val missingLocation =
          settings.showCoordinates &&
            _state.value.point == null &&
            locationProvider.hasPermission()
        _state.update {
          it.copy(
            captured = target,
            processing = false,
            message = if (missingLocation) "定位未完成，水印已省略经纬度" else null,
          )
        }
        Log.i(TAG, "captured ${target.name} rows=${content.rows.size}")
      } else {
        _state.update { it.copy(processing = false, message = "照片保存失败，请重试") }
      }
    }
  }

  fun onCaptureFailed(reason: String?) {
    _state.update { it.copy(message = "拍照失败：${reason ?: "未知原因"}") }
  }

  /** 重拍：删掉成品，回到取景。 */
  fun retake() {
    pendingReturnToCamera = false
    leftForShare = false
    val captured = _state.value.captured
    _state.update { it.copy(captured = null) }
    captured?.delete()
  }

  // ------------------------------------------------------------------ 分享

  fun share() {
    val file = _state.value.captured ?: return
    // 先登记“分享后回取景”，保证 share() 拉起面板、Activity 进入 PAUSE 时标记已存在。
    pendingReturnToCamera = true
    leftForShare = false
    viewModelScope.launch {
      val outcome =
        runCatchingCancellable {
            shareCoordinator.share(
              file = file,
              mime = "image/jpeg",
              chooserTitle = "分享现场照片",
            )
          }
          .getOrElse { error ->
            ShareOutcome(
              accepted = false,
              reason = "分享异常：${error.javaClass.simpleName}",
              message = "分享异常：${error.javaClass.simpleName}",
            )
          }
      if (!outcome.accepted) {
        pendingReturnToCamera = false
        leftForShare = false
        _state.update { it.copy(message = "分享失败：${outcome.reason ?: "未知原因"}") }
      }
      Log.i(TAG, "share accepted=${outcome.accepted} file=${file.name}")
    }
  }

  /** 本页被分享面板/目标应用盖住：只有发起过分享才记“离开去分享”。 */
  fun onHostPaused() {
    if (pendingReturnToCamera) leftForShare = true
  }

  /** 分享结束回到本页：清空成片预览、回到取景；不删除成品文件。 */
  fun onHostResumed() {
    if (!pendingReturnToCamera || !leftForShare) return
    pendingReturnToCamera = false
    leftForShare = false
    _state.update { it.copy(captured = null) }
  }

  // ------------------------------------------------------------------ 其它

  fun toggleLens() {
    _state.update {
      it.copy(
        lensFacing =
          if (it.lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT
          else CameraSelector.LENS_FACING_BACK
      )
    }
  }

  fun showMessage(message: String) {
    _state.update { it.copy(message = message) }
  }

  fun consumeMessage() {
    _state.update { it.copy(message = null) }
  }

  companion object {
    private const val TAG = "Camera"

    fun from(context: Context): CameraViewModel {
      val app = context.applicationContext
      return CameraViewModel(
        appContext = app,
        store = createCameraSettingsStore(app),
        locationProvider = LocationProvider(app),
        shareCoordinator = shareCoordinator(app),
      )
    }
  }
}
