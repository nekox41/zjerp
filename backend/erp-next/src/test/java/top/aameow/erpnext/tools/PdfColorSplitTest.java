package top.aameow.erpnext.tools;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PdfColorSplitTest {

    @Test
    void splitsMixedBwAndColorPagesPreservingOrderAndText() throws Exception {
        byte[] sourceBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

            // Page 1: B&W only
            addPage(doc, font, "PAGE_1_BW", Color.BLACK, false);
            // Page 2: Red stamp rectangle (Color)
            addPage(doc, font, "PAGE_2_COLOR", new Color(210, 35, 35), true);
            // Page 3: Grayscale rectangle (B&W)
            addPage(doc, font, "PAGE_3_GRAY", new Color(110, 110, 110), true);
            // Page 4: Blue text (Color)
            addPage(doc, font, "PAGE_4_BLUE", new Color(25, 95, 220), false);

            doc.save(out);
            sourceBytes = out.toByteArray();
        }

        PdfColorSplitService svc = new PdfColorSplitService();
        PdfColorSplitService.SplitResult result = svc.split(sourceBytes, PdfColorSplitService.Sensitivity.STANDARD);

        assertEquals(4, result.totalPages());
        assertEquals(List.of(1, 3), result.bwPageNumbers());
        assertEquals(List.of(2, 4), result.colorPageNumbers());
        assertNotNull(result.bwPdfBytes());
        assertNotNull(result.colorPdfBytes());

        try (PDDocument bwDoc = Loader.loadPDF(result.bwPdfBytes());
             PDDocument colorDoc = Loader.loadPDF(result.colorPdfBytes())) {
            assertEquals(2, bwDoc.getNumberOfPages());
            assertEquals(2, colorDoc.getNumberOfPages());

            PDFTextStripper stripper = new PDFTextStripper();
            String bwText = stripper.getText(bwDoc);
            String colorText = stripper.getText(colorDoc);

            assertTrue(bwText.contains("PAGE_1_BW"));
            assertTrue(bwText.contains("PAGE_3_GRAY"));
            assertTrue(bwText.indexOf("PAGE_1_BW") < bwText.indexOf("PAGE_3_GRAY"));

            assertTrue(colorText.contains("PAGE_2_COLOR"));
            assertTrue(colorText.contains("PAGE_4_BLUE"));
            assertTrue(colorText.indexOf("PAGE_2_COLOR") < colorText.indexOf("PAGE_4_BLUE"));
        }
    }

    @Test
    void handlesAllBwPdfGracefully() throws Exception {
        byte[] sourceBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            addPage(doc, font, "ONLY_BW_1", Color.BLACK, false);
            addPage(doc, font, "ONLY_BW_2", new Color(60, 60, 60), true);
            doc.save(out);
            sourceBytes = out.toByteArray();
        }

        PdfColorSplitService svc = new PdfColorSplitService();
        PdfColorSplitService.SplitResult result = svc.split(sourceBytes, PdfColorSplitService.Sensitivity.STANDARD);

        assertEquals(2, result.totalPages());
        assertEquals(List.of(1, 2), result.bwPageNumbers());
        assertTrue(result.colorPageNumbers().isEmpty());
        assertNotNull(result.bwPdfBytes());
        assertNull(result.colorPdfBytes());
    }

    private static void addPage(PDDocument doc, PDType1Font font, String text, Color color, boolean drawBox) throws Exception {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            if (drawBox) {
                cs.setNonStrokingColor(color);
                cs.addRect(72, 620, 140, 48);
                cs.fill();
            }
            cs.beginText();
            cs.setNonStrokingColor(drawBox ? Color.BLACK : color);
            cs.setFont(font, 16);
            cs.newLineAtOffset(72, 720);
            cs.showText(text);
            cs.endText();
        }
    }
}
