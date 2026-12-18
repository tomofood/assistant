package com.example.assistant.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.ui.invoice.ReviewUiState
import com.example.assistant.ui.theme.Theme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 发票首页：筛选卡、空态、列表与底部统计。 */
class MainScreenTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun emptyState_showsFilterScanAndEmptyHint() {
    setContent(state = ReviewUiState.Idle, rows = emptyList(), selected = emptySet())

    composeTestRule.onNodeWithText("当前筛选条件").assertIsDisplayed()
    composeTestRule.onNodeWithText("最近 7 天").assertIsDisplayed()
    composeTestRule.onNodeWithText("最新 200 封邮件").assertIsDisplayed()
    composeTestRule.onNodeWithText("扫描邮箱").assertIsDisplayed()
    composeTestRule.onNodeWithText("从微信/手机导入文件").assertIsDisplayed()
    composeTestRule.onNodeWithText("还没有扫描到发票。").assertExists()
    composeTestRule
      .onNodeWithText("点击上面的 扫描邮箱 按钮开始扫描，或在设置里放宽筛选条件")
      .assertExists()
  }

  @Test
  fun scannedRows_showProjectAndTotal() {
    val rows =
      listOf(
        invoice("a", "车票：南昌西-安庆", LocalDate.of(2026, 11, 20), 1250),
        invoice("b", "餐饮费", LocalDate.of(2026, 11, 18), 10000),
      )
    setContent(state = ReviewUiState.Idle, rows = rows, selected = emptySet())

    composeTestRule.onNodeWithText("车票：南昌西-安庆").assertIsDisplayed()
    composeTestRule.onNodeWithText("¥12.50").assertIsDisplayed()
    composeTestRule.onNodeWithText("共 2 张 · ¥112.50").assertExists()
    composeTestRule.onNodeWithText("打包并分享").assertExists()
  }

  @Test
  fun batchMode_usesSelectedCountAndSelectedAmount() {
    val rows =
      listOf(
        invoice("a", "车票：南昌西-安庆", LocalDate.of(2026, 11, 20), 1250),
        invoice("b", "餐饮费", LocalDate.of(2026, 11, 18), 10000),
      )
    setContent(state = ReviewUiState.Idle, rows = rows, selected = setOf("a"))

    composeTestRule.onNodeWithText("全选").assertExists()
    composeTestRule.onNodeWithText("已选 1 / 共 2 张 · ¥12.50").assertExists()
  }

  @Test
  fun batchMode_withNothingSelected_disablesPack() {
    val rows =
      listOf(
        invoice("a", "车票：南昌西-安庆", LocalDate.of(2026, 11, 20), 1250),
        invoice("b", "餐饮费", LocalDate.of(2026, 11, 18), 10000),
      )
    setContent(state = ReviewUiState.Idle, rows = rows, selected = emptySet())

    composeTestRule.onNodeWithText("打包并分享").assertIsEnabled()

    composeTestRule.onNodeWithText("批量选择").performClick()

    composeTestRule.onNodeWithText("未选择发票 · 共 2 张").assertExists()
    composeTestRule.onNodeWithText("打包并分享").assertIsNotEnabled()
  }

  @Test
  fun scanning_showsProgressAndCancel() {
    setContent(
      state = ReviewUiState.Scanning("正在下载第 3/45 个附件", done = 3, total = 45),
      rows = emptyList(),
      selected = emptySet(),
    )

    composeTestRule.onNodeWithText("扫描中…").assertIsDisplayed()
    composeTestRule.onNodeWithText("正在下载第 3/45 个附件").assertIsDisplayed()
    composeTestRule.onNodeWithText("取消扫描").assertIsDisplayed()
  }

  @Test
  fun longList_canScrollToLastRow() {
    val rows =
      (0 until 40).map { index ->
        invoice(
          id = "id-$index",
          project = "项目 $index",
          date = LocalDate.of(2026, 11, 20),
          cents = 1000 + index,
        )
      }
    setContent(state = ReviewUiState.Idle, rows = rows, selected = emptySet())

    composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("项目 39"))
    composeTestRule.onNodeWithText("项目 39").assertExists()
  }

  @Test
  fun clearTemporaryFiles_showsConfirmationAndCallsBack() {
    var cleared = 0
    setContent(
      state = ReviewUiState.Idle,
      rows = listOf(invoice("a", "餐饮费", LocalDate.of(2026, 11, 18), 10000)),
      selected = emptySet(),
      onClear = { cleared++ },
    )

    composeTestRule.onNodeWithContentDescription("清理临时文件").performClick()
    composeTestRule.onNodeWithText("将删除已下载的发票附件", substring = true).assertExists()
    composeTestRule.onNodeWithText("清理").performClick()

    assertEquals(1, cleared)
  }

  @Test
  fun localImportButton_invokesCallback() {
    var imports = 0
    setContent(
      state = ReviewUiState.Idle,
      rows = emptyList(),
      selected = emptySet(),
      onImportLocal = { imports++ },
    )

    composeTestRule.onNodeWithText("从微信/手机导入文件").performClick()
    assertEquals(1, imports)
  }

  private fun setContent(
    state: ReviewUiState,
    rows: List<InvoicePreview>,
    selected: Set<String>,
    onClear: () -> Unit = {},
    onImportLocal: () -> Unit = {},
  ) {
    composeTestRule.setContent {
      Theme {
        InvoiceHomeScreen(
          state = state,
          settings = InvoiceScanSettings(InvoiceScanRange.Last7Days, 200),
          scanned = rows,
          selectedIds = selected,
          message = null,
          onMessageShown = {},
          onScan = {},
          onCancelScan = {},
          onToggleSelected = {},
          onSelectAll = {},
          onClearSelection = {},
          onPackAndShare = {},
          onCancelPack = {},
          onAdjust = {},
          onOpenSettings = {},
          onClearTemporaryFiles = onClear,
          onImportLocal = onImportLocal,
        )
      }
    }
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
