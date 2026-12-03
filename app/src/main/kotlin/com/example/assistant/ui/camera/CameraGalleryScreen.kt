package com.example.assistant.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.assistant.camera.CameraPhoto
import com.example.assistant.ui.components.AppConfirmDialog
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.theme.Dimens
import java.io.File
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val TILE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val VIEWER_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * 拍照历史：浏览 files/photos 下的成品，支持全屏查看、分享、单张/批量删除。
 *
 * 由拍照页的“相册”入口打开；入口在成片预览/分享进行中隐藏，避免删掉当前预览文件。
 */
@Composable
fun CameraGalleryScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val viewModel: CameraGalleryViewModel = viewModel { CameraGalleryViewModel.from(context) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  var viewer by remember { mutableStateOf<CameraPhoto?>(null) }
  var confirmDelete by remember { mutableStateOf<List<CameraPhoto>>(emptyList()) }

  LaunchedEffect(Unit) { viewModel.refresh() }
  LaunchedEffect(state.message) {
    val message = state.message ?: return@LaunchedEffect
    viewModel.consumeMessage()
    snackbarHostState.showSnackbar(message)
  }
  // 确认框打开时交给 AlertDialog 处理返回，避免父级 BackHandler 抢先清选择。
  BackHandler(enabled = confirmDelete.isEmpty()) {
    when {
      viewer != null -> viewer = null
      state.selecting -> viewModel.exitSelection()
      else -> onBack()
    }
  }

  AppScaffold(
    title = "拍照历史",
    onBack = { if (state.selecting) viewModel.exitSelection() else onBack() },
    backLabel = "返回",
    snackbarHostState = snackbarHostState,
    actions = {
      if (state.photos.isNotEmpty()) {
        TextButton(
          onClick = {
            if (state.selecting) viewModel.exitSelection() else viewModel.startSelection()
          }
        ) {
          Text(if (state.selecting) "取消" else "选择")
        }
      }
    },
    bottomBar = {
      if (state.selecting) {
        SelectionBar(
          selectedCount = state.selected.size,
          onSelectAll = viewModel::selectAll,
          onClear = viewModel::clearSelection,
          onDelete = {
            val photos = state.photos.filter { it.id in state.selected }
            if (photos.isNotEmpty()) confirmDelete = photos
          },
        )
      }
    },
  ) { padding ->
    when {
      state.loading ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
          Text("加载中…")
        }
      state.photos.isEmpty() ->
        EmptyGallery(
          modifier = Modifier.fillMaxSize().padding(padding),
          onBack = onBack,
        )
      else ->
        LazyVerticalGrid(
          columns = GridCells.Fixed(3),
          modifier = Modifier.fillMaxSize().padding(padding),
          contentPadding = PaddingValues(4.dp),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          items(state.photos, key = { it.id }) { photo ->
            PhotoTile(
              photo = photo,
              selecting = state.selecting,
              selected = photo.id in state.selected,
              onClick = {
                if (state.selecting) viewModel.toggleSelected(photo.id) else viewer = photo
              },
            )
          }
        }
    }
  }

  viewer?.let { photo ->
    PhotoViewerDialog(
      photo = photo,
      onDismiss = { viewer = null },
      onShare = { viewModel.share(photo) },
      onDelete = {
        viewer = null
        confirmDelete = listOf(photo)
      },
    )
  }

  if (confirmDelete.isNotEmpty()) {
    val count = confirmDelete.size
    AppConfirmDialog(
      title = "删除照片",
      text =
        if (count == 1) "删除后不可恢复，确定删除这张照片？"
        else "删除后不可恢复，确定删除选中的 $count 张照片？",
      confirmText = "删除",
      destructive = true,
      onConfirm = {
        val photos = confirmDelete
        confirmDelete = emptyList()
        viewModel.deletePhotos(photos)
      },
      onDismiss = { confirmDelete = emptyList() },
    )
  }
}

@Composable
private fun SelectionBar(
  selectedCount: Int,
  onSelectAll: () -> Unit,
  onClear: () -> Unit,
  onDelete: () -> Unit,
) {
  Surface(tonalElevation = 2.dp) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = 2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          "已选 $selectedCount 张",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleSmall,
        )
        TextButton(onClick = onSelectAll) { Text("全选") }
        TextButton(onClick = onClear) { Text("全不选") }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onDelete, enabled = selectedCount > 0) {
          Text("删除所选", color = MaterialTheme.colorScheme.error)
        }
      }
    }
  }
}

@Composable
private fun PhotoTile(
  photo: CameraPhoto,
  selecting: Boolean,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(6.dp)
  val bitmap = rememberSampledBitmap(photo.file, THUMBNAIL_MAX_SIZE)
  Box(
    modifier =
      Modifier
        .aspectRatio(1f)
        .clip(shape)
        .then(
          if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
          else Modifier
        )
        .clickable(onClick = onClick)
  ) {
    if (bitmap != null) {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "拍照成品",
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
      )
    } else {
      Box(Modifier.fillMaxSize().background(Color.DarkGray), contentAlignment = Alignment.Center) {
        Text("加载失败", color = Color.White, style = MaterialTheme.typography.labelSmall)
      }
    }
    Text(
      photo.takenAt.format(TILE_TIME),
      modifier =
        Modifier
          .align(Alignment.BottomStart)
          .background(Color.Black.copy(alpha = 0.55f))
          .padding(horizontal = 4.dp, vertical = 2.dp),
      color = Color.White,
      style = MaterialTheme.typography.labelSmall,
    )
    if (selecting) {
      Box(
        modifier =
          Modifier
            .align(Alignment.TopEnd)
            .padding(6.dp)
            .size(22.dp)
            .background(
              if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f),
              CircleShape,
            )
            .border(1.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        if (selected) {
          Text(
            "✓",
            color = MaterialTheme.colorScheme.onPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
          )
        }
      }
    }
  }
}

@Composable
private fun EmptyGallery(
  modifier: Modifier,
  onBack: () -> Unit,
) {
  Box(modifier, contentAlignment = Alignment.Center) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.sm), horizontalAlignment = Alignment.CenterHorizontally) {
      Text("还没有拍照成品", style = MaterialTheme.typography.titleMedium)
      Text(
        "拍照并保存后，会出现在这里",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Button(onClick = onBack) { Text("去拍照") }
    }
  }
}

@Composable
private fun PhotoViewerDialog(
  photo: CameraPhoto,
  onDismiss: () -> Unit,
  onShare: () -> Unit,
  onDelete: () -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
      Box(modifier = Modifier.fillMaxSize()) {
        val bitmap = rememberSampledBitmap(photo.file, VIEWER_MAX_SIZE)
        if (bitmap != null) {
          Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "拍照成品",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
          )
        } else {
          Text(
            "图片加载失败",
            modifier = Modifier.align(Alignment.Center),
            color = Color.White,
          )
        }
        Row(
          modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(onClick = onDismiss) { Text("关闭", color = Color.White) }
        }
        Column(
          modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            photo.takenAt.format(VIEWER_TIME),
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelMedium,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            TextButton(onClick = onShare) { Text("分享", color = Color.White) }
            TextButton(onClick = onDelete) {
              Text("删除", color = MaterialTheme.colorScheme.error)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun rememberSampledBitmap(file: File, maxSize: Int): Bitmap? {
  val modified = remember(file.path) { file.lastModified() }
  val bitmap by
    produceState<Bitmap?>(initialValue = null, file.path, modified, maxSize) {
      value = withContext(Dispatchers.IO) { decodeSampled(file, maxSize) }
    }
  return bitmap
}

private fun decodeSampled(file: File, maxSize: Int): Bitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(file.absolutePath, bounds)
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
  var sample = 1
  while (
    bounds.outWidth / (sample * 2) >= maxSize || bounds.outHeight / (sample * 2) >= maxSize
  ) {
    sample *= 2
  }
  val options = BitmapFactory.Options().apply { inSampleSize = sample }
  return runCatching { BitmapFactory.decodeFile(file.absolutePath, options) }.getOrNull()
}

private const val THUMBNAIL_MAX_SIZE = 320
private const val VIEWER_MAX_SIZE = 1600
