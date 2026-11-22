package com.example.assistant.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import com.example.assistant.ExportTemplates
import com.example.assistant.InvoiceReview
import com.example.assistant.Settings
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.records.RecordsScreen
import com.example.assistant.ui.records.RecordsViewModel
import com.example.assistant.ui.reimbursement.ReimbursementScreen
import com.example.assistant.ui.reimbursement.ReimbursementViewModel

/** 底部导航的三个入口；默认仍落发票管理。 */
private enum class HomeTab(val label: String, val glyph: String) {
  INVOICE("发票管理", "票"),
  REIMBURSEMENT("报销统计", "销"),
  RECORDS("工作记录", "记"),
}

/**
 * 主页骨架：底部导航（发票管理 / 报销统计 / 工作记录）+ 每个 tab 的页面。
 *
 * 报销与工作记录的 ViewModel 都提到外层，切 tab 不会丢筛选状态、也不会重读数据库；
 * 发票打包仍以整页压在返回栈上。
 */
@Composable
fun HomeScaffold(
  onNavigate: (NavKey) -> Unit,
  invoiceViewModel: InvoiceReviewViewModel,
) {
  var tab by rememberSaveable { mutableStateOf(HomeTab.INVOICE) }
  val context = LocalContext.current
  val reimbursementViewModel: ReimbursementViewModel =
    viewModel(key = "reimbursement") { ReimbursementViewModel.from(context) }
  val recordsViewModel: RecordsViewModel =
    viewModel(key = "records") { RecordsViewModel.from(context) }

  Scaffold(
    bottomBar = {
      NavigationBar {
        HomeTab.entries.forEach { item ->
          NavigationBarItem(
            selected = tab == item,
            onClick = { tab = item },
            icon = {
              Text(item.glyph, style = MaterialTheme.typography.titleMedium)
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
            onScan = {
              invoiceViewModel.start()
              onNavigate(InvoiceReview)
            },
            onOpenSettings = { onNavigate(Settings) },
          )
        HomeTab.REIMBURSEMENT -> ReimbursementScreen(reimbursementViewModel)
        HomeTab.RECORDS ->
          RecordsScreen(
            viewModel = recordsViewModel,
            onOpenTemplates = { onNavigate(ExportTemplates) },
          )
      }
    }
  }
}