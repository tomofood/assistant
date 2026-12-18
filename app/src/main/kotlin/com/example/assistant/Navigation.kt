package com.example.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.LocalInvoiceImportViewModel
import com.example.assistant.ui.main.HomeScaffold
import com.example.assistant.ui.records.ExportTemplatesScreen
import com.example.assistant.ui.records.ExportTemplatesViewModel
import com.example.assistant.ui.settings.SettingsScreen
import com.example.assistant.ui.settings.SettingsViewModel

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Main)
  val context = LocalContext.current
  val invoiceViewModel: InvoiceReviewViewModel =
    viewModel { InvoiceReviewViewModel.from(context) }
  val localImportViewModel: LocalInvoiceImportViewModel =
    viewModel { LocalInvoiceImportViewModel.from(context) }

  // 微信/手机分享进来时先回到主页（发票 tab），再交给导入流程；每条请求只消费一次。
  LaunchedEffect(Unit) {
    LocalImportRequests.flow.collect { uris ->
      while (backStack.isNotEmpty() && backStack.last() != Main) backStack.removeLastOrNull()
      if (backStack.isEmpty()) backStack.add(Main)
      localImportViewModel.start(uris)
    }
  }

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          HomeScaffold(
            onNavigate = { key -> backStack.add(key) },
            invoiceViewModel = invoiceViewModel,
            localImportViewModel = localImportViewModel,
          )
        }
        entry<Settings> {
          val context = LocalContext.current
          SettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            viewModel = viewModel { SettingsViewModel.from(context) },
          )
        }
        entry<ExportTemplates> {
          val context = LocalContext.current
          ExportTemplatesScreen(
            viewModel = viewModel { ExportTemplatesViewModel.from(context) },
            onBack = { backStack.removeLastOrNull() },
          )
        }
      },
  )
}
