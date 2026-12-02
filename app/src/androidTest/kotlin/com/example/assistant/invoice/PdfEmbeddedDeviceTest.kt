package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 12306 新版 PDF 的内嵌铁路 XML 回归：PDF 没有 ZIP/OFD，但 /EmbeddedFiles 里有
 * rai_issuer_*.xml。本测试在设备上合成一份带内嵌 XML 的最小 PDF，验证
 * PdfTextExtractor 能读出 XML，且 InvoiceMetadataReader.readEmbeddedXml 能取五字段。
 *
 * 手动入口：adb shell am instrument -w -e class com.example.assistant.invoice.PdfEmbeddedDeviceTest
 * -e assistant.pdf.embedded true com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class PdfEmbeddedDeviceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun `从PDF内嵌铁路XML取五字段`() {
    assumeTrue("需要 -e assistant.pdf.embedded true", enabled())
    val file = File(context.cacheDir, "railway-embedded-test.pdf")
    buildPdf(file)

    val pdf = PdfTextExtractor(context).extract(file)!!
    assertEquals(1, pdf.embeddedFiles.size)
    val embedded = pdf.embeddedFiles.single()
    assertEquals(EMBEDDED_NAME, embedded.name)
    assertTrue("内嵌 XML 应非空", embedded.bytes.isNotEmpty())

    val metadata =
      InvoiceMetadataReader().readEmbeddedXml("pdf-embedded:${embedded.name}", embedded.bytes)!!

    assertEquals("26349130926002396202", metadata.invoiceNumber)
    assertEquals(LocalDate.of(2026, 12, 2), metadata.displayDate)
    assertEquals(5700, metadata.amountCents)
    assertEquals("车票：芜湖-安庆", metadata.project)
    assertEquals("12306", metadata.seller)
    Log.i(TAG, "embedded ${embedded.name} ${metadata.describe()}")
  }

  private fun buildPdf(file: File) {
    PDDocument().use { document ->
      document.addPage(PDPage())
      val embeddedFile =
        PDEmbeddedFile(
          document,
          ByteArrayInputStream(RAIL_XML.toByteArray(Charsets.UTF_8)),
        ).apply { setSubtype("text/xml") }
      val spec =
        PDComplexFileSpecification().apply {
          setFile(EMBEDDED_NAME)
          setEmbeddedFile(embeddedFile)
        }
      val tree =
        PDEmbeddedFilesNameTreeNode().apply {
          names = mapOf(EMBEDDED_NAME to spec)
        }
      val names =
        PDDocumentNameDictionary(document.documentCatalog).apply {
          embeddedFiles = tree
        }
      document.documentCatalog.names = names
      document.save(file)
    }
  }

  private fun enabled(): Boolean =
    InstrumentationRegistry.getArguments().getString("assistant.pdf.embedded") == "true"

  private companion object {
    const val TAG = "PdfEmbeddedDeviceTest"
    const val EMBEDDED_NAME = "rai_issuer_20261202_26349130926002396202.xml"

    val RAIL_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <xbrl xmlns="http://www.xbrl.org/2003/instance"
            xmlns:rai="http://xbrl.mof.gov.cn/taxonomy/2021-11-30/rai"
            xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
        <context id="c1"><entity><identifier scheme="http://xbrl.mof.gov.cn">26349130926002396202</identifier></entity></context>
        <rai:TypeOfVoucher contextRef="c1">电子发票（铁路电子客票）</rai:TypeOfVoucher>
        <rai:ElectronicInvoiceRailwayETicketNumber contextRef="c1">26349130926002396202</rai:ElectronicInvoiceRailwayETicketNumber>
        <rai:DateOfIssue contextRef="c1">2026-12-02</rai:DateOfIssue>
        <rai:IssueParty contextRef="c1" xsi:nil="true"/>
        <rai:DepartureStation contextRef="c1">芜湖</rai:DepartureStation>
        <rai:DestinationStation contextRef="c1">安庆</rai:DestinationStation>
        <rai:TravelDate contextRef="c1">2026-12-02</rai:TravelDate>
        <rai:Fare contextRef="c1" unitRef="CNY" decimals="2">57.00</rai:Fare>
      </xbrl>
    """.trimIndent()
  }
}
