package com.example.assistant.ui.camera

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.camera.CameraPhoto
import com.example.assistant.common.runCatchingCancellable
import com.example.assistant.camera.CameraPhotoStore
import com.example.assistant.share.ShareCoordinator
import com.example.assistant.share.ShareOutcome
import com.example.assistant.share.shareCoordinator
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CameraGalleryUiState(
  val loading: Boolean = true,
  val photos: List<CameraPhoto> = emptyList(),
  val selecting: Boolean = false,
  val selected: Set<String> = emptySet(),
  val message: String? = null,
)

/**
 * 拍照历史页的编排：文件索引、选择、删除、分享。
 *
 * 文件系统是唯一数据源，删除后重新扫描；不缓存缩略图，不在 ViewModel 里解码 Bitmap。
 */
class CameraGalleryViewModel(
  private val photosDir: File,
  private val shareCoordinator: ShareCoordinator,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _state = MutableStateFlow(CameraGalleryUiState())
  val state: StateFlow<CameraGalleryUiState> = _state.asStateFlow()

  fun refresh() {
    viewModelScope.launch {
      val loaded = runCatchingCancellable { withContext(ioDispatcher) { CameraPhotoStore.list(photosDir) } }
      val photos = loaded.getOrNull()
      _state.update { current ->
        if (photos == null) {
          current.copy(loading = false, message = "读取照片失败")
        } else {
          current.copy(
            loading = false,
            photos = photos,
            selected = current.selected.intersect(photos.map { it.id }.toSet()),
          )
        }
      }
    }
  }

  fun startSelection() {
    if (_state.value.photos.isEmpty()) return
    _state.update { it.copy(selecting = true, selected = emptySet()) }
  }

  fun exitSelection() {
    _state.update { it.copy(selecting = false, selected = emptySet()) }
  }

  fun toggleSelected(id: String) {
    _state.update { current ->
      if (!current.selecting || current.photos.none { it.id == id }) return@update current
      val selected = if (id in current.selected) current.selected - id else current.selected + id
      current.copy(selected = selected)
    }
  }

  fun selectAll() {
    _state.update { current ->
      if (!current.selecting) current
      else current.copy(selected = current.photos.map { it.id }.toSet())
    }
  }

  fun clearSelection() {
    _state.update { it.copy(selected = emptySet()) }
  }

  fun deleteSelected() {
    val current = _state.value
    deletePhotos(current.photos.filter { it.id in current.selected })
  }

  fun deletePhotos(photos: List<CameraPhoto>) {
    if (photos.isEmpty()) return
    viewModelScope.launch {
      val outcome =
        runCatchingCancellable {
            withContext(ioDispatcher) {
              val result = CameraPhotoStore.delete(photos)
              result to CameraPhotoStore.list(photosDir)
            }
          }
          .getOrNull()
      if (outcome == null) {
        _state.update { it.copy(message = "删除失败") }
        return@launch
      }
      val result = outcome.first
      val remaining = outcome.second
      val message =
        when {
          result.deleted == 0 -> "删除失败"
          result.failed > 0 -> "已删除 " + result.deleted + " 张，" + result.failed + " 张失败"
          else -> "已删除 " + result.deleted + " 张"
        }
      _state.update {
        it.copy(
          photos = remaining,
          selecting = false,
          selected = emptySet(),
          message = message,
        )
      }
    }
  }

  fun share(photo: CameraPhoto) {
    if (!photo.file.isFile) {
      _state.update { it.copy(message = "照片不存在，可能已被删除") }
      refresh()
      return
    }
    val outcome =
      runCatchingCancellable {
          shareCoordinator.share(photo.file, mime = "image/jpeg", chooserTitle = "分享现场照片")
        }
        .getOrElse { error ->
          ShareOutcome(
            accepted = false,
            reason = error.javaClass.simpleName,
            message = "分享异常：" + error.javaClass.simpleName,
          )
        }
    if (!outcome.accepted) {
      _state.update { it.copy(message = outcome.message) }
    }
  }

  fun consumeMessage() {
    _state.update { it.copy(message = null) }
  }

  companion object {
    fun from(context: Context): CameraGalleryViewModel {
      val app = context.applicationContext
      return CameraGalleryViewModel(
        photosDir = File(app.filesDir, "photos"),
        shareCoordinator = shareCoordinator(app),
      )
    }
  }
}
