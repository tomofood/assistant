package com.example.assistant.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.assistant.invoice.BundlePlan
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.ui.invoice.ReviewUiState
import com.example.assistant.ui.theme.Theme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test

/** 发票 tab：空态与「已扫描」简表。 */
class MainScreenTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun emptyState_showsScanEntry() {
    composeTestRule.setContent {
      Theme {
        InvoiceHomeScreen(
          state = ReviewUiState.Idle,
          scanned = emptyList(),
          onScan = {},
          onOpenSettings = {},
        )
      }
    }

    composeTestRule.onNodeWithText("未扫描").assertIsDisplayed()
    composeTestRule.onNodeWithText("还没有扫描记录，点击扫描").assertIsDisplayed()
    composeTestRule.onNodeWithText("扫描新发票").assertIsDisplayed()
  }

  @Test
  fun scannedRows_showProjectAndTotal() {
    val rows =
      listOf(
        invoice("a", "车票：南昌西-安庆", LocalDate.of(2026, 11, 20), 1250),
        invoice("b", "餐饮费", LocalDate.of(2026, 11, 18), 10000),
      )
    composeTestRule.setContent {
      Theme {
        InvoiceHomeScreen(
          state = ReviewUiState.Preview(rows, BundlePlan.of(rows)),
          scanned = rows,
          onScan = {},
          onOpenSettings = {},
        )
      }
    }

    composeTestRule.onNodeWithText("已扫描 2 张").assertIsDisplayed()
    composeTestRule.onNodeWithText("车票：南昌西-安庆").assertIsDisplayed()
    composeTestRule.onNodeWithText("¥12.50").assertIsDisplayed()
    composeTestRule.onNodeWithText("合计 · 共 2 张 · ¥112.50").assertIsDisplayed()
  }

  private fun invoice(
    id: String,
    project: String,
    date: LocalDate,
    cents: Int,
  ): InvoicePreview =
    InvoicePreview(
      stableId = id,
      contentHash = "hash-$id",
      fileName = "$id.pdf",
      project = project,
      displayDate = date,
      amountCents = cents,
    )
}
