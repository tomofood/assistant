import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;

/**
 * 生成 README §4.5.3 的两份合成回归样本（真机那份 zip 已不在工作区）。
 *
 * <p>用法（桌面侧，jars 见 build/pdfbox-libs）：
 *
 * <pre>
 * javac -encoding UTF-8 -cp "build/pdfbox-libs/*" -d build/pdfbox-libs/classes tools/PdfRegressionSamples.java
 * java -cp "build/pdfbox-libs/*;build/pdfbox-libs/classes" PdfRegressionSamples app/src/androidTest/assets/regression C:/Windows/Fonts
 * </pre>
 *
 * <p>两份样本各自复现一种真实缺陷，不是随手造的 PDF：
 *
 * <ul>
 *   <li>{@code cmap-conflict.pdf} —— 跨字体 CMap 字形冲突。数字层（Helvetica）印 542.00，
 *       另有一个「噪声大写」伍佰肆拾贰圆整（楷体），真实大写与真实数字（伍佰捌拾贰圆整 /
 *       582.00）在同一个黑体分组里。合并文本里两个大写都能被数字印证，只有「单个字体自己的
 *       大写 + 自己的数字」这一条证据能分出 582.00；
 *   <li>{@code nul-between-glyphs.pdf} —— 字形间 NUL。小写金额写成 {@code ¥1␀06.00}，
 *       那个「空格」字形的 ToUnicode 被改成 U+0000（真实样本里是 CID 0 字形），于是
 *       {@code 106.00} 在数字层被拆成 {@code 06.00} 伪数，只能靠大写 壹佰零陆圆整 拿到 106.00。
 * </ul>
 *
 * <p>NUL 这份要两段保存：PDFBox 在第一次保存时才生成 ToUnicode，改完再存一次才会落盘。
 */
public final class PdfRegressionSamples {
  public static void main(String[] args) throws Exception {
    File out = new File(args.length > 0 ? args[0] : ".");
    File fontDir = new File(args.length > 1 ? args[1] : "C:/Windows/Fonts");
    out.mkdirs();

    File conflict = new File(out, "cmap-conflict.pdf");
    buildCmapConflict(conflict, fontDir);
    System.out.println("wrote " + conflict + " bytes=" + conflict.length());

    File nul = new File(out, "nul-between-glyphs.pdf");
    buildNulBetweenGlyphs(nul, fontDir);
    System.out.println("wrote " + nul + " bytes=" + nul.length());
  }

  private static void buildCmapConflict(File target, File fontDir) throws Exception {
    try (PDDocument doc = new PDDocument()) {
      PDPage page = new PDPage(PDRectangle.A4);
      doc.addPage(page);

      // 楷体只用来承载「噪声大写」，黑体承载真实大写与真实数字：字体不同 → CMap 分组不同。
      PDFont noise = PDType0Font.load(doc, new java.io.FileInputStream(new File(fontDir, "simkai.ttf")), true);
      PDFont real = PDType0Font.load(doc, new java.io.FileInputStream(new File(fontDir, "simhei.ttf")), true);
      PDFont digits = PDType1Font.HELVETICA;

      try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
        writeLine(cs, noise, 72, 760, "电子发票（普通发票）");
        writeLine(cs, noise, 72, 730, "价税合计（大写）伍佰肆拾贰圆整");
        writeLine(cs, real, 72, 700, "价税合计（大写）伍佰捌拾贰圆整");
        writeLine(cs, digits, 72, 670, "542.00");
        writeLine(cs, real, 72, 640, "合计 582.00");
        writeLine(cs, real, 72, 610, "开票日期：2026年07月16日");
      }
      doc.save(target);
    }
  }

  private static void buildNulBetweenGlyphs(File target, File fontDir) throws Exception {
    File tmp = File.createTempFile("nul-between-glyphs-", ".pdf");
    try {
      try (PDDocument doc = new PDDocument()) {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        PDFont font = PDType0Font.load(doc, new java.io.FileInputStream(new File(fontDir, "simhei.ttf")), true);

        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
          writeLine(cs, font, 72, 760, "电子发票（普通发票）");
          writeLine(cs, font, 72, 730, "价税合计（大写）壹佰零陆圆整");
          // 空格两侧是「1」与「06.00」：空格字形的 ToUnicode 稍后改成 U+0000，
          // 数字层就会读到 `¥1␀06.00`，只剩 `06.00` 这一个伪数。
          writeLine(cs, font, 72, 700, "（小写）￥1 06.00");
          writeLine(cs, font, 72, 670, "发票号码：26362000001234567890");
          writeLine(cs, font, 72, 640, "开票日期：2026年07月01日");
        }
        doc.save(tmp);
      }

      try (PDDocument doc = PDDocument.load(tmp)) {
        int patched = patchSpaceGlyphToNul(doc);
        if (patched == 0) throw new IllegalStateException("没找到空格字形的 ToUnicode 条目");
        System.out.println("patched space glyphs=" + patched);
        doc.save(target);
      }
    } finally {
      tmp.delete();
    }
  }

  private static void writeLine(PDPageContentStream cs, PDFont font, float x, float y, String text)
      throws Exception {
    cs.beginText();
    cs.setFont(font, 12);
    cs.newLineAtOffset(x, y);
    cs.showText(text);
    cs.endText();
  }

  /** 把映射到 U+0020 的 ToUnicode 条目改成 U+0000，返回改了几条。 */
  private static int patchSpaceGlyphToNul(PDDocument doc) throws Exception {
    int patched = 0;
    for (PDPage page : doc.getPages()) {
      PDResources resources = page.getResources();
      if (resources == null) continue;
      for (COSName name : resources.getFontNames()) {
        PDFont font = resources.getFont(name);
        if (!(font instanceof PDType0Font)) continue;
        COSDictionary dict = font.getCOSObject();
        COSBase base = dict.getDictionaryObject(COSName.TO_UNICODE);
        if (!(base instanceof COSStream)) continue;

        String cmap;
        try (InputStream in = ((COSStream) base).createInputStream()) {
          cmap = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        StringBuilder rebuilt = new StringBuilder();
        for (String line : cmap.split("\n")) {
          String out = line;
          if (line.contains("<0020>") && line.trim().startsWith("<")) {
            out = line.replace("<0020>", "<0000>");
            if (!out.equals(line)) patched++;
          }
          rebuilt.append(out).append('\n');
        }
        if (rebuilt.toString().equals(cmap + "\n")) continue;

        COSStream replacement = doc.getDocument().createCOSStream();
        try (OutputStream os = replacement.createOutputStream(COSName.FLATE_DECODE)) {
          os.write(rebuilt.toString().getBytes(StandardCharsets.ISO_8859_1));
        }
        dict.setItem(COSName.TO_UNICODE, replacement);
      }
    }
    return patched;
  }

  private PdfRegressionSamples() {}
}
