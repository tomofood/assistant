package com.example.assistant.ui.invoice

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.ui.theme.Theme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 补全弹窗的取消入口：结束整轮打包，不逐张放弃。 */
class InvoiceEditDialogTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun cancelPack_invokesCallback() {
    var cancelled = false
    composeTestRule.setContent {
      Theme {
        InvoiceEditDialog(
          invoice =
            InvoicePreview(
              stableId = "a",
              contentHash = "hash-a",
              fileName = "a.pdf",
              project = "项目",
            ),
          ordinal = 1,
          total = 1,
          message = null,
          onSave = {},
          onAbandon = {},
          onCancelPack = { cancelled = true },
        )
      }
    }

    composeTestRule.onNodeWithText("取消打包").performClick()
    composeTestRule.runOnIdle { assertTrue(cancelled) }
  }
}
