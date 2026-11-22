package com.example.assistant

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.assistant.ui.invoice.InvoiceReviewScreen
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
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

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          HomeScaffold(
            onNavigate = { key -> backStack.add(key) },
            invoiceViewModel = invoiceViewModel,
          )
        }
        entry<Settings> {
          val context = LocalContext.current
          SettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            viewModel = viewModel { SettingsViewModel.from(context) },
          )
        }
        entry<InvoiceReview> {
          InvoiceReviewScreen(
            onBack = { backStack.removeLastOrNull() },
            viewModel = invoiceViewModel,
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