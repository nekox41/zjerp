package top.aameow.erpnext.files;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class PdfPreviewTest {
    @Test void displaysUploadNameWithoutChangingArchive(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("archive.pdf");
        try (var pdf = new PDDocument()) {
            pdf.addPage(new PDPage());
            pdf.getDocumentInformation().setTitle("Microsoft Word - ???.docx");
            pdf.save(path.toFile());
        }
        byte[] original = Files.readAllBytes(path);
        try (var preview = Loader.loadPDF(FileController.previewCopy(path,"工程师资料.pdf"))) {
            assertEquals("工程师资料.pdf",preview.getDocumentInformation().getTitle());
            assertEquals(1,preview.getNumberOfPages());
        }
        assertArrayEquals(original,Files.readAllBytes(path));
    }
}
