package com.example.assistant.data.settings

import com.example.assistant.invoice.InvoiceScanRange
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class InvoiceScanSettingsTest {
  @Test
  fun `四种范围编码后可原样解码`() {
    val values =
      listOf(
        InvoiceScanRange.All,
        InvoiceScanRange.Last5Days,
        InvoiceScanRange.Last7Days,
        InvoiceScanRange.Between(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31)),
      )
    values.forEach { range ->
      assertEquals(range, InvoiceScanRangeCodec.decode(InvoiceScanRangeCodec.encode(range)))
    }
  }

  @Test
  fun `未知或损坏的范围回退到不限`() {
    assertEquals(InvoiceScanRange.All, InvoiceScanRangeCodec.decode(null))
    assertEquals(InvoiceScanRange.All, InvoiceScanRangeCodec.decode(""))
    assertEquals(InvoiceScanRange.All, InvoiceScanRangeCodec.decode("last3"))
    assertEquals(InvoiceScanRange.All, InvoiceScanRangeCodec.decode("between:2026-06-01"))
    assertEquals(InvoiceScanRange.All, InvoiceScanRangeCodec.decode("between:2026-06-01:2026-13-01"))
    assertEquals(
      InvoiceScanRange.All,
      InvoiceScanRangeCodec.decode("between:2026-07-31:2026-06-01"),
    )
  }

  @Test
  fun `临时覆盖优先于默认值`() {
    val defaults = InvoiceScanSettings(InvoiceScanRange.Last7Days, 200)

    assertEquals(defaults, defaults.withOverrides(limit = null, range = null))
    assertEquals(200, defaults.withOverrides(limit = null, range = InvoiceScanRange.All).limit)
    assertEquals(
      InvoiceScanRange.Last5Days,
      defaults.withOverrides(limit = 100, range = InvoiceScanRange.Last5Days).range,
    )
    assertEquals(100, defaults.withOverrides(limit = 100, range = null).limit)
  }

  @Test
  fun `N 收敛到 50 到 1000`() {
    val defaults = InvoiceScanSettings()
    assertEquals(50, defaults.withOverrides(limit = 10, range = null).limit)
    assertEquals(1000, defaults.withOverrides(limit = 5000, range = null).limit)
    assertEquals(200, InvoiceScanSettings(limit = 200).limit)
  }
}
