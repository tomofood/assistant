package com.example.assistant.invoice

import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceMetadataReaderTest {

  private val reader = InvoiceMetadataReader()
  private val tempDirs = mutableListOf<File>()

  @After
  fun cleanUp() {
    tempDirs.forEach { it.deleteRecursively() }
  }

  @Test
  fun `铁路票从 rai xml 读取号码 出行日期 票价与车票项目名`() {
    val ofd = ofdOf(
      "OFD.xml" to "<ofd:OFD xmlns:ofd=\"http://www.ofdspec.org/2016\"/>",
      "Doc_0/Attachs/rai_issuer_20260612_26369125403002090091.xml" to RAIL_XML,
    )

    val metadata = reader.read(ofd)!!

    assertEquals("26369125403002090091", metadata.invoiceNumber)
    assertEquals(LocalDate.of(2026, 6, 11), metadata.displayDate)
    assertEquals(13300, metadata.amountCents)
    assertEquals("车票：南昌西-安庆", metadata.project)
    assertEquals("12306", metadata.seller)
    assertTrue(metadata.sources.getValue(InvoiceMetadataReader.FIELD_DISPLAY_DATE).contains("TravelDate"))
  }

  @Test
  fun `PDF 内嵌铁路 XML 与 OFD 内的解析一致`() {
    val metadata =
      reader.readEmbeddedXml(
        "pdf-embedded:rai_issuer_20261202_26349130926002396202.xml",
        RAIL_XML.toByteArray(Charsets.UTF_8),
      )!!

    assertEquals("26369125403002090091", metadata.invoiceNumber)
    assertEquals(LocalDate.of(2026, 6, 11), metadata.displayDate)
    assertEquals(13300, metadata.amountCents)
    assertEquals("车票：南昌西-安庆", metadata.project)
    assertEquals("12306", metadata.seller)
    assertTrue(
      metadata.sources.getValue(InvoiceMetadataReader.FIELD_AMOUNT_CENTS).startsWith("pdf-embedded:")
    )
  }

  @Test
  fun `PDF 内嵌 XML 无可识别字段时返回 null`() {
    assertNull(
      reader.readEmbeddedXml("pdf-embedded:empty.xml", "<root/>".toByteArray(Charsets.UTF_8))
    )
  }

  @Test
  fun `铁路票缺出行日期时回落到开票日期`() {
    val xml = RAIL_XML.replace("<rai:TravelDate contextRef=\"c1\">2026-06-11</rai:TravelDate>", "")
    val ofd = ofdOf(
      "OFD.xml" to "<ofd:OFD xmlns:ofd=\"http://www.ofdspec.org/2016\"/>",
      "Doc_0/Attachs/rai_issuer_x.xml" to xml,
    )

    val metadata = reader.read(ofd)!!

    assertEquals(LocalDate.of(2026, 6, 12), metadata.displayDate)
    assertTrue(metadata.sources.getValue(InvoiceMetadataReader.FIELD_DISPLAY_DATE).contains("DateOfIssue"))
  }

  @Test
  fun `铁路票缺到达站时不拼项目名`() {
    val xml = RAIL_XML.replace("<rai:DestinationStation contextRef=\"c1\">安庆</rai:DestinationStation>", "")
    val ofd = ofdOf(
      "OFD.xml" to "<ofd:OFD xmlns:ofd=\"http://www.ofdspec.org/2016\"/>",
      "Doc_0/Attachs/rai_issuer_x.xml" to xml,
    )

    val metadata = reader.read(ofd)!!

    assertNull(metadata.project)
    assertEquals("12306", metadata.seller)
  }

  @Test
  fun `数电票 OFD 从 CustomData 与 CustomTag 文本引用取字段`() {
    val ofd = ofdOf(
      "OFD.xml" to STANDARD_OFD_XML,
      "Doc_0/Tags/CustomTag.xml" to STANDARD_CUSTOM_TAG,
      "Doc_0/Pages/Page_0/Content.xml" to STANDARD_PAGE,
    )

    val metadata = reader.read(ofd)!!

    assertEquals("26362000000974333356", metadata.invoiceNumber)
    assertEquals(LocalDate.of(2026, 6, 5), metadata.displayDate)
    assertEquals(4000, metadata.amountCents)
    assertEquals("江西德亨餐饮有限公司", metadata.seller)
    assertNull("数电票没有出发站", metadata.project)
    assertTrue(metadata.sources.getValue(InvoiceMetadataReader.FIELD_SELLER).contains("CustomTag.xml"))
  }

  @Test
  fun `数电票缺 CustomTag 时价税合计用合计金额加合计税额`() {
    val ofd = ofdOf(
      "OFD.xml" to STANDARD_OFD_XML,
      "Doc_0/Pages/Page_0/Content.xml" to STANDARD_PAGE,
    )

    val metadata = reader.read(ofd)!!

    assertEquals(4000, metadata.amountCents)
    assertNull(metadata.seller)
    assertTrue(metadata.sources.getValue(InvoiceMetadataReader.FIELD_AMOUNT_CENTS).contains("合计金额"))
  }

  @Test
  fun `独立数电票 XML 可直接读取`() {
    val xml = """
      <?xml version="1.0" encoding="utf-8"?>
      <EInvoice><EInvoiceData>
        <SellerInformation><SellerName>江西德亨餐饮有限公司</SellerName></SellerInformation>
        <BasicInformation>
          <TotalAmWithoutTax>39.60</TotalAmWithoutTax>
          <TotalTaxAm>0.40</TotalTaxAm>
          <TotalTax-includedAmount>40.00</TotalTax-includedAmount>
          <ItemName>*生产生活服务*餐饮费</ItemName>
        </BasicInformation>
        <InvoiceNumber>26362000000974333356</InvoiceNumber>
        <IssueTime>2026-06-05</IssueTime>
      </EInvoiceData></EInvoice>
    """.trimIndent()
    val file = tempFile("einvoice.xml", xml.toByteArray())

    val metadata = reader.read(file)!!

    assertEquals("26362000000974333356", metadata.invoiceNumber)
    assertEquals(LocalDate.of(2026, 6, 5), metadata.displayDate)
    assertEquals(4000, metadata.amountCents)
    assertEquals("江西德亨餐饮有限公司", metadata.seller)
  }

  @Test
  fun `parsedFrom 为空时直接返回 null`() {
    val dir = tempDir()
    assertNull(reader.read(dir, null))
    assertNull(reader.read(dir, ""))
  }

  @Test
  fun `文件不存在或损坏时返回 null 不抛异常`() {
    val dir = tempDir()
    assertNull(reader.read(File(dir, "missing.ofd")))

    val broken = File(dir, "broken.ofd").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    assertNull(reader.read(broken))

    val brokenXml = File(dir, "broken.xml").apply { writeText("<EInvoice>") }
    assertNull(reader.read(brokenXml))
  }

  @Test
  fun `不存在的日期留 null 而不是顺延`() {
    val xml = STANDARD_OFD_XML.replace("2026年06月05日", "2026年02月30日")
    val ofd = ofdOf("OFD.xml" to xml)

    val metadata = reader.read(ofd)!!

    assertNull(metadata.displayDate)
    assertEquals("26362000000974333356", metadata.invoiceNumber)
    assertFalse(metadata.isEmpty)
  }

  @Test
  fun `金额超过两位小数时不四舍五入`() {
    val xml = STANDARD_OFD_XML.replace("<ofd:CustomData Name=\"合计金额\">39.60<", "<ofd:CustomData Name=\"合计金额\">39.605<")
    val ofd = ofdOf("OFD.xml" to xml)

    val metadata = reader.read(ofd)!!

    assertNull(metadata.amountCents)
  }

  @Test
  fun `金额换算只用 BigDecimal`() {
    // 7.55 + 0.45 在 Double 下会得到 7.999999999999999，BigDecimal 必须给出 800。
    val xml = STANDARD_OFD_XML
      .replace("39.60", "7.55")
      .replace("0.40", "0.45")
    val ofd = ofdOf("OFD.xml" to xml)

    val metadata = reader.read(ofd)!!

    assertEquals(BigDecimal("8.00").movePointRight(2).toInt(), metadata.amountCents)
  }

  @Test
  fun `摘要包含字段与来源`() {
    val ofd = ofdOf("OFD.xml" to STANDARD_OFD_XML)
    val description = reader.read(ofd)!!.describe()

    assertTrue(description.contains("number=26362000000974333356"))
    assertTrue(description.contains("amountCents=4000"))
    assertTrue(description.contains("sources="))
  }

  private fun ofdOf(vararg entries: Pair<String, String>): File {
    val file = File(tempDir(), "invoice.ofd")
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
      entries.forEach { (name, content) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    return file
  }

  private fun tempFile(name: String, bytes: ByteArray): File {
    val file = File(tempDir(), name)
    file.writeBytes(bytes)
    return file
  }

  private fun tempDir(): File =
    Files.createTempDirectory("invoice-meta").toFile().also { tempDirs += it }

  private companion object {
    val RAIL_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <xbrl xmlns="http://www.xbrl.org/2003/instance"
            xmlns:rai="http://xbrl.mof.gov.cn/taxonomy/2021-11-30/rai"
            xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
        <context id="c1"><entity><identifier scheme="http://xbrl.mof.gov.cn">26369125403002090091</identifier></entity></context>
        <rai:TypeOfVoucher contextRef="c1">电子发票（铁路电子客票）</rai:TypeOfVoucher>
        <rai:ElectronicInvoiceRailwayETicketNumber contextRef="c1">26369125403002090091</rai:ElectronicInvoiceRailwayETicketNumber>
        <rai:DateOfIssue contextRef="c1">2026-06-12</rai:DateOfIssue>
        <rai:IssueParty contextRef="c1" xsi:nil="true"/>
        <rai:DepartureStation contextRef="c1">南昌西</rai:DepartureStation>
        <rai:DestinationStation contextRef="c1">安庆</rai:DestinationStation>
        <rai:TravelDate contextRef="c1">2026-06-11</rai:TravelDate>
        <rai:Fare contextRef="c1" unitRef="CNY" decimals="2">133.00</rai:Fare>
      </xbrl>
    """.trimIndent()

    val STANDARD_OFD_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <ofd:OFD xmlns:ofd="http://www.ofdspec.org/2016">
        <ofd:DocBody><ofd:DocInfo><ofd:CustomDatas>
          <ofd:CustomData Name="发票号码">26362000000974333356</ofd:CustomData>
          <ofd:CustomData Name="合计金额">39.60</ofd:CustomData>
          <ofd:CustomData Name="合计税额">0.40</ofd:CustomData>
          <ofd:CustomData Name="开票日期">2026年06月05日</ofd:CustomData>
        </ofd:CustomDatas></ofd:DocInfo></ofd:DocBody>
      </ofd:OFD>
    """.trimIndent()

    val STANDARD_CUSTOM_TAG = """
      <?xml version="1.0" encoding="UTF-8"?>
      <ofd:root xmlns:ofd="http://www.ofdspec.org/2016">
        <ofd:Seller><ofd:SellerName><ofd:ObjectRef PageRef="61">6927</ofd:ObjectRef></ofd:SellerName></ofd:Seller>
        <ofd:TaxInclusiveTotalAmount><ofd:ObjectRef PageRef="61">6935</ofd:ObjectRef><ofd:ObjectRef PageRef="61">6936</ofd:ObjectRef></ofd:TaxInclusiveTotalAmount>
      </ofd:root>
    """.trimIndent()

    val STANDARD_PAGE = """
      <?xml version="1.0" encoding="UTF-8"?>
      <ofd:Page xmlns:ofd="http://www.ofdspec.org/2016">
        <ofd:Content>
          <ofd:TextObject ID="6927"><ofd:TextCode>江西德亨餐饮有限公司</ofd:TextCode></ofd:TextObject>
          <ofd:TextObject ID="6935"><ofd:TextCode>¥</ofd:TextCode></ofd:TextObject>
          <ofd:TextObject ID="6936"><ofd:TextCode>40.00</ofd:TextCode></ofd:TextObject>
        </ofd:Content>
      </ofd:Page>
    """.trimIndent()
  }
}
