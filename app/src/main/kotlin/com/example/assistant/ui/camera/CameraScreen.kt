package com.example.assistant.ui.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.R
import com.example.assistant.camera.GeoPoint
import com.example.assistant.camera.WatermarkBackdrop
import com.example.assistant.camera.WatermarkColor
import com.example.assistant.camera.WatermarkLayout
import com.example.assistant.camera.WatermarkPosition
import com.example.assistant.camera.WatermarkSettings
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.theme.Dimens
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 现场拍照页：CameraX 取景 + 实时水印预览 → 拍照 → 合成水印 → 预览确认 → 分享。
 *
 * 分享面板拉起后由 ViewModel 置 `askRecord`，这里弹「是否录入新的工作记录」；
 * 选「是」通过 [onCreateRecord] 把水印地点交给工作记录模块（企业名称预填）。
 */
@Composable
fun CameraScreen(
  viewModel: CameraViewModel,
  onCreateRecord: (location: String) -> Unit,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }

  var hasCamera by remember { mutableStateOf(hasPermission(context, Manifest.permission.CAMERA)) }
  var hasLocation by remember { mutableStateOf(hasLocationPermission(context)) }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
      if (grants.containsKey(Manifest.permission.CAMERA)) {
        hasCamera = grants[Manifest.permission.CAMERA] == true
      }
      if (
        grants.containsKey(Manifest.permission.ACCESS_FINE_LOCATION) ||
          grants.containsKey(Manifest.permission.ACCESS_COARSE_LOCATION)
      ) {
        hasLocation = hasLocationPermission(context)
        if (hasLocation) viewModel.locate()
      }
    }

  // 首次进入拍照 tab 时一次申请相机 + 定位；拒绝后仍可点页面上的按钮重试。
  LaunchedEffect(Unit) {
    if (!hasCamera || !hasLocation) {
      permissionLauncher.launch(
        arrayOf(
          Manifest.permission.CAMERA,
          Manifest.permission.ACCESS_FINE_LOCATION,
          Manifest.permission.ACCESS_COARSE_LOCATION,
        )
      )
    }
  }

  // 从系统设置返回时重新判断权限，授权后不用重启 App；
  // 分享面板/目标应用盖住本页时会先 ON_PAUSE，回来后 ON_RESUME 才算分享结束。
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
    hasCamera = hasPermission(context, Manifest.permission.CAMERA)
    hasLocation = hasLocationPermission(context)
    viewModel.onHostResumed()
  }
  LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
    viewModel.onHostPaused()
  }

  LaunchedEffect(state.message) {
    val message = state.message ?: return@LaunchedEffect
    viewModel.consumeMessage()
    snackbarHostState.showSnackbar(message)
  }

  AppScaffold(
    title = "现场拍照",
    snackbarHostState = snackbarHostState,
    actions = {
      IconButton(onClick = viewModel::openSettings) {
        Icon(Icons.Outlined.Settings, contentDescription = "水印设置")
      }
    },
  ) { padding ->
    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
      val captured = state.captured
      when {
        !hasCamera ->
          CameraPermissionCard(
            onRequest = {
              permissionLauncher.launch(
                arrayOf(
                  Manifest.permission.CAMERA,
                  Manifest.permission.ACCESS_FINE_LOCATION,
                  Manifest.permission.ACCESS_COARSE_LOCATION,
                )
              )
            },
            onOpenSettings = { openAppSettings(context) },
          )

        captured != null ->
          CapturedPreview(
            file = captured,
            onRetake = viewModel::retake,
            onShare = viewModel::share,
          )

        else ->
          CameraPreview(
            state = state,
            viewModel = viewModel,
            hasLocation = hasLocation,
            onFlip = viewModel::toggleLens,
            onLocate = {
              if (hasLocation) {
                viewModel.locate()
              } else {
                permissionLauncher.launch(
                  arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                  )
                )
              }
            },
          )
      }

      if (state.processing) {
        Box(
          modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
          contentAlignment = Alignment.Center,
        ) {
          Text("正在合成水印…", color = Color.White, style = MaterialTheme.typography.titleMedium)
        }
      }
    }
  }

  if (state.settingsOpen) {
    WatermarkSettingsDialog(
      settings = state.settings,
      onDismiss = viewModel::dismissSettings,
      onSave = viewModel::closeSettings,
    )
  }

  if (state.askRecord) {
    AlertDialog(
      onDismissRequest = viewModel::dismissAskRecord,
      title = { Text("分享完成") },
      text = {
        Text(
          "是否录入新的工作记录？企业名称将填入水印地点：${
            state.settings.location.ifBlank { "（地点为空）" }
          }"
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            val location = state.settings.location
            viewModel.dismissAskRecord()
            onCreateRecord(location)
          }
        ) { Text("是") }
      },
      dismissButton = {
        TextButton(onClick = viewModel::dismissAskRecord) { Text("否") }
      },
    )
  }
}

// ------------------------------------------------------------------ 取景

@Composable
private fun CameraPreview(
  state: CameraUiState,
  viewModel: CameraViewModel,
  hasLocation: Boolean,
  onFlip: () -> Unit,
  onLocate: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
  val imageCapture =
    remember {
      ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .build()
    }
  var cameraError by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(state.lensFacing) {
    cameraError = null
    val provider =
      runCatching { context.awaitCameraProvider() }
        .getOrElse {
          cameraError = "相机初始化失败：${it.javaClass.simpleName}"
          return@LaunchedEffect
        }
    val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
    val selector =
      runCatching { CameraSelector.Builder().requireLensFacing(state.lensFacing).build() }
        .getOrNull()
    if (selector == null) {
      cameraError = "没有可用的摄像头"
      return@LaunchedEffect
    }
    runCatching {
        provider.unbindAll()
        provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
      }
      .onFailure { cameraError = "无法打开相机：${it.message}" }
  }

  DisposableEffect(Unit) {
    onDispose {
      runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
    }
  }

  val takePicture: () -> Unit = {
    val blocked = viewModel.captureBlocked()
    if (blocked != null) {
      viewModel.showMessage(blocked)
    } else {
      // 经纬度还没拿到时顺手再定位一次；拍完仍为空就只隐藏这一行。
      viewModel.locate()
      val file = viewModel.newCaptureFile()
      runCatching { imageCapture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0 }
      imageCapture.takePicture(
        ImageCapture.OutputFileOptions.Builder(file).build(),
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
          override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
            viewModel.onCaptured(file)
          }

          override fun onError(exception: ImageCaptureException) {
            file.delete()
            viewModel.onCaptureFailed(exception.message)
          }
        },
      )
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
      AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
      WatermarkOverlay(
        settings = state.settings,
        point = state.point,
        modifier = Modifier.fillMaxSize(),
      )
      if (cameraError != null) {
        Text(
          cameraError.orEmpty(),
          modifier = Modifier.align(Alignment.Center).padding(Dimens.md),
          color = Color.White,
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    }

    Surface(tonalElevation = 3.dp) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = Dimens.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        TextButton(onClick = onLocate) {
          Text(
            when {
              state.locating -> "定位中…"
              state.point != null -> "已定位"
              hasLocation -> "重新定位"
              else -> "开启定位"
            }
          )
        }
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(72.dp).clickable(onClick = takePicture),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              painter = painterResource(R.drawable.ic_camera),
              contentDescription = "拍照",
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(32.dp),
            )
          }
        }
        TextButton(onClick = onFlip) { Text("翻转") }
      }
    }
  }
}

/**
 * 实时水印预览：位置/字号/颜色/底色与最终合成保持同一套配置。
 *
 * 排版规则跟 [WatermarkPainter] 一致：标题居中加粗、下方横线（关闭标题时一起消失），
 * 其余每行「名称左对齐 / 内容右对齐」，中间至少隔一个字。成片才是准的，这里只是近似。
 */
@Composable
private fun WatermarkOverlay(
  settings: WatermarkSettings,
  point: GeoPoint?,
  modifier: Modifier = Modifier,
) {
  val content = settings.content(point)
  if (content.isEmpty) return
  val panelColor =
    if (settings.color == WatermarkColor.BLACK) Color.White.copy(alpha = 0.75f)
    else Color.Black.copy(alpha = 0.45f)
  val shadow =
    if (settings.backdrop == WatermarkBackdrop.NONE) null
    else Shadow(color = Color.Black, offset = androidx.compose.ui.geometry.Offset(0f, 2f), blurRadius = 6f)
  val tint = settings.color.toComposeColor()

  BoxWithConstraints(
    modifier = modifier.padding(Dimens.sm),
    contentAlignment = settings.position.toAlignment(),
  ) {
    // 预览字号按可用宽度等比计算，与成片「图片宽度 × fraction」保持同一比例；
    // 写死 sp 在 1080p 与 4K 上差别明显，预览会误导。
    val unit = (maxWidth.value * settings.fontSize.fraction).dp
    val bodySize = unit.value.sp
    val titleSize = bodySize * WatermarkLayout.TITLE_SCALE
    val lineHeight = bodySize * WatermarkLayout.LINE_HEIGHT_FACTOR
    val padding = unit * WatermarkLayout.PADDING_EM
    val dividerGap = unit * WatermarkLayout.DIVIDER_GAP_EM
    val dividerHeight = (unit * WatermarkLayout.DIVIDER_THICKNESS_EM).coerceAtLeast(1.dp)
    val textStyle = LocalTextStyle.current.copy(shadow = shadow, lineHeight = lineHeight)

    // 用固有宽度撑开整块：宽度取「最宽的一行（名称 + 1 字 + 内容）」与标题的较大者，
    // 标题才能在水印范围内居中，各行内容才能对齐到同一条右边。
    Column(
      modifier =
        Modifier
          .width(IntrinsicSize.Max)
          .then(
            if (settings.backdrop == WatermarkBackdrop.PANEL) {
              Modifier.background(panelColor, RoundedCornerShape(6.dp))
            } else {
              Modifier
            }
          )
          .padding(horizontal = padding, vertical = padding),
    ) {
      content.title?.let { title ->
        Text(
          text = title,
          modifier = Modifier.fillMaxWidth(),
          color = tint,
          fontSize = titleSize,
          lineHeight = titleSize * WatermarkLayout.LINE_HEIGHT_FACTOR,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
          style = textStyle,
        )
        Spacer(Modifier.height(dividerGap))
        Box(Modifier.fillMaxWidth().height(dividerHeight).background(tint))
        Spacer(Modifier.height(dividerGap))
      }
      content.rows.forEach { row ->
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = row.label,
            color = tint,
            fontSize = bodySize,
            style = textStyle,
          )
          Spacer(Modifier.width(unit))
          Text(
            text = row.value,
            modifier = Modifier.weight(1f),
            color = tint,
            fontSize = bodySize,
            maxLines = 1,
            textAlign = TextAlign.End,
            style = textStyle,
          )
        }
      }
    }
  }
}

// ------------------------------------------------------------------ 成品预览

@Composable
private fun CapturedPreview(
  file: File,
  onRetake: () -> Unit,
  onShare: () -> Unit,
) {
  val bitmap =
    remember(file) {
      val options = BitmapFactory.Options().apply { inSampleSize = 2 }
      BitmapFactory.decodeFile(file.absolutePath, options)
    }
  Column(modifier = Modifier.fillMaxSize()) {
    Box(
      modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black),
      contentAlignment = Alignment.Center,
    ) {
      if (bitmap != null) {
        Image(
          bitmap = bitmap.asImageBitmap(),
          contentDescription = "拍照预览",
          modifier = Modifier.fillMaxSize(),
          contentScale = ContentScale.Fit,
        )
      } else {
        Text("照片读取失败", color = Color.White)
      }
    }
    Surface(tonalElevation = 3.dp) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(Dimens.md),
        horizontalArrangement = Arrangement.spacedBy(Dimens.sm),
      ) {
        OutlinedButton(onClick = onRetake, modifier = Modifier.weight(1f)) { Text("重拍") }
        Button(onClick = onShare, modifier = Modifier.weight(1f)) { Text("分享") }
      }
    }
  }
}

// ------------------------------------------------------------------ 权限

@Composable
private fun CameraPermissionCard(
  onRequest: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(Dimens.lg),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Card(modifier = Modifier.fillMaxWidth()) {
      Column(
        modifier = Modifier.padding(Dimens.md),
        verticalArrangement = Arrangement.spacedBy(Dimens.sm),
      ) {
        Text("需要相机权限", style = MaterialTheme.typography.titleMedium)
        Text(
          "拍照与实时水印预览都需要相机权限；经纬度水印需要定位权限，拒绝时只隐藏经纬度。",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.xs)) {
          Button(onClick = onRequest) { Text("授权") }
          TextButton(onClick = onOpenSettings) { Text("去系统设置") }
        }
      }
    }
  }
}

// ------------------------------------------------------------------ 工具

private suspend fun Context.awaitCameraProvider(): ProcessCameraProvider =
  suspendCancellableCoroutine { continuation ->
    val future = ProcessCameraProvider.getInstance(this)
    future.addListener(
      {
        runCatching { future.get() }
          .onSuccess { continuation.resume(it) }
          .onFailure { continuation.resumeWithException(it) }
      },
      ContextCompat.getMainExecutor(this),
    )
  }

private fun hasPermission(context: Context, permission: String): Boolean =
  ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun hasLocationPermission(context: Context): Boolean =
  hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
    hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun openAppSettings(context: Context) {
  val intent =
    Intent(
      Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
      Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  runCatching { context.startActivity(intent) }
}

private fun WatermarkPosition.toAlignment(): Alignment =
  when (this) {
    WatermarkPosition.TOP_LEFT -> Alignment.TopStart
    WatermarkPosition.TOP_RIGHT -> Alignment.TopEnd
    WatermarkPosition.BOTTOM_LEFT -> Alignment.BottomStart
    WatermarkPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
  }

private fun WatermarkColor.toComposeColor(): Color =
  when (this) {
    WatermarkColor.WHITE -> Color.White
    WatermarkColor.BLACK -> Color.Black
    WatermarkColor.YELLOW -> Color(0xFFFFEB3B)
  }
