package com.example.assistant

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.assistant.ui.invoice.InvoiceReviewScreen
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.main.MainScreen
import androidx.compose.ui.platform.LocalContext

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Main)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(onItemClick = { navKey -> backStack.add(navKey) })
        }
        entry<InvoiceReview> {
          val context = LocalContext.current
          InvoiceReviewScreen(
            onBack = { backStack.removeLastOrNull() },
            viewModel = viewModel { InvoiceReviewViewModel.from(context) },
          )
        }
      },
  )
}
