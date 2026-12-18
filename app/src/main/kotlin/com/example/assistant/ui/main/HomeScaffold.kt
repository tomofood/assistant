package com.example.assistant.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.outlined.AccountBox
import androidx.compose.material.icons.outlined.Create
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import com.example.assistant.ExportTemplates
import com.example.assistant.R
import com.example.assistant.Settings
import com.example.assistant.ui.camera.CameraScreen
import com.example.assistant.ui.camera.CameraViewModel
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.LocalImportState
import com.example.assistant.ui.invoice.LocalInvoiceImportViewModel
import com.example.assistant.ui.records.RecordsScreen
import com.example.assistant.ui.records.RecordsViewModel
import com.example.assistant.ui.reimbursement.ReimbursementScreen
import com.example.assistant.ui.reimbursement.ReimbursementViewModel

/** 底部导航的四个入口；默认仍落发票管理。 */
private enum class HomeTab(val label: String) {
  INVOICE("发票管理"),
  REIMBURSEMENT("报销统计"),
  RECORDS("工作记录"),
  CAMERA("现场拍照"),
}

@Composable
private fun HomeTab.icon(selected: Boolean): ImageVector =
  when (this) {
    HomeTab.INVOICE ->
      if (selected) Icons.AutoMirrored.Filled.List else Icons.AutoMirrored.Outlined.List
    HomeTab.REIMBURSEMENT ->
      if (selected) Icons.Filled.AccountBox else Icons.Outlined.AccountBox
    HomeTab.RECORDS -> if (selected) Icons.Filled.Create else Icons.Outlined.Create
    HomeTab.CAMERA -> ImageVector.vectorResource(R.drawable.ic_camera)
  }

/**
 * 主页骨架：底部导航（发票管理 / 报销统计 / 工作记录）+ 每个 tab 的页面。
 *
 * 三个 tab 的 ViewModel 都提到外层，切 tab 不会丢筛选状态、也不会重读数据库；
 * 发票的扫描/补全/打包/分享全部在首页卡片内完成，不再跳独立页面。
 */
@Composable
fun HomeScaffold(
  onNavigate: (NavKey) -> Unit,
  invoiceViewModel: InvoiceReviewViewModel,
  localImportViewModel: LocalInvoiceImportViewModel,
) {
  var tab by rememberSaveable { mutableStateOf(HomeTab.INVOICE) }
  val context = LocalContext.current
  val localImportState by localImportViewModel.state.collectAsStateWithLifecycle()

  // 分享入口可能在当前 tab 不是发票时到达；导入流程一启动就切回发票 tab。
  LaunchedEffect(localImportState !is LocalImportState.Idle) {
    if (localImportState !is LocalImportState.Idle) tab = HomeTab.INVOICE
  }
  val reimbursementViewModel: ReimbursementViewModel =
    viewModel(key = "reimbursement") { ReimbursementViewModel.from(context) }
  val recordsViewModel: RecordsViewModel =
    viewModel(key = "records") { RecordsViewModel.from(context) }
  val cameraViewModel: CameraViewModel =
    viewModel(key = "camera") { CameraViewModel.from(context) }

  AppScaffold(
    title = null,
    bottomBar = {
      NavigationBar {
        HomeTab.entries.forEach { item ->
          NavigationBarItem(
            selected = tab == item,
            onClick = {
              if (tab != item) {
                tab = item
                // 发票打包后会自动写进报销统计；切到该 tab 时重读一次，不置 loading。
                if (item == HomeTab.REIMBURSEMENT) reimbursementViewModel.refresh()
              }
            },
            icon = {
              Icon(
                imageVector = item.icon(selected = tab == item),
                contentDescription = item.label,
              )
            },
            label = { Text(item.label) },
          )
        }
      }
    },
    // 各 tab 自己处理状态栏；这里只让出底部导航高度，避免内层 Scaffold 重复加 inset。
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { padding ->
    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
      when (tab) {
        HomeTab.INVOICE ->
          MainScreen(
            viewModel = invoiceViewModel,
            importViewModel = localImportViewModel,
            onOpenSettings = { onNavigate(Settings) },
          )
        HomeTab.REIMBURSEMENT -> ReimbursementScreen(reimbursementViewModel)
        HomeTab.RECORDS ->
          RecordsScreen(
            viewModel = recordsViewModel,
            onOpenTemplates = { onNavigate(ExportTemplates) },
          )
        HomeTab.CAMERA -> CameraScreen(viewModel = cameraViewModel)
      }
    }
  }
}