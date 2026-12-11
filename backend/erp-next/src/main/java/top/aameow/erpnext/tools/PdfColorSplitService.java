package top.aameow.erpnext.tools;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/** Detects color vs monochrome PDF pages and splits them into two PDFs preserving original page order and vector quality. */
@Service
public class PdfColorSplitService {
    private static final float ANALYSIS_DPI = 110f;

    public enum Sensitivity {
        STRICT(6, 8),
        STANDARD(18, 25),
        RELAXED(32, 80);

        final int diffThreshold;
        final int minColorPixels;

        Sensitivity(int diffThreshold, int minColorPixels) {
            this.diffThreshold = diffThreshold;
            this.minColorPixels = minColorPixels;
        }

        public static Sensitivity parse(String raw) {
            if (raw == null || raw.isBlank()) return STANDARD;
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "strict" -> STRICT;
                case "relaxed" -> RELAXED;
                default -> STANDARD;
            };
        }
    }

    public record PageAnalysis(int pageNumber, boolean color, int colorPixels, int totalPixels, double colorRatioPercent) {}

    public record SplitResult(
        int totalPages,
        List<Integer> bwPageNumbers,
        List<Integer> colorPageNumbers,
        List<PageAnalysis> pages,
        byte[] bwPdfBytes,
        byte[] colorPdfBytes,
        long durationMs
    ) {}

    public SplitResult split(byte[] pdfBytes, Sensitivity sensitivity) {
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择非空的 PDF 文件");
        }
        long startedAt = System.currentTimeMillis();
        try (PDDocument srcDoc = Loader.loadPDF(pdfBytes)) {
            if (srcDoc.isEncrypted()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "暂不支持受密码保护的加密 PDF，请先解除密码后再上传");
            }
            int total = srcDoc.getNumberOfPages();
            if (total == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该 PDF 不包含任何页面");
            }

            PDFRenderer renderer = new PDFRenderer(srcDoc);
            renderer.setSubsamplingAllowed(true);

            List<Integer> bwIndices = new ArrayList<>();
            List<Integer> colorIndices = new ArrayList<>();
            List<PageAnalysis> details = new ArrayList<>(total);

            for (int i = 0; i < total; i++) {
                BufferedImage img = renderer.renderImageWithDPI(i, ANALYSIS_DPI, ImageType.RGB);
                PageAnalysis analysis = analyzeImage(i + 1, img, sensitivity);
                details.add(analysis);
                if (analysis.color()) {
                    colorIndices.add(i);
                } else {
                    bwIndices.add(i);
                }
            }

            byte[] bwBytes = bwIndices.isEmpty() ? null : buildSubDocument(srcDoc, bwIndices);
            byte[] colorBytes = colorIndices.isEmpty() ? null : buildSubDocument(srcDoc, colorIndices);

            List<Integer> bwPageNumbers = bwIndices.stream().map(idx -> idx + 1).toList();
            List<Integer> colorPageNumbers = colorIndices.stream().map(idx -> idx + 1).toList();
            return new SplitResult(
                total,
                bwPageNumbers,
                colorPageNumbers,
                details,
                bwBytes,
                colorBytes,
                System.currentTimeMillis() - startedAt
            );
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无法解析该 PDF 文件，请确认文件未损坏：" + e.getMessage());
        }
    }

    private PageAnalysis analyzeImage(int pageNumber, BufferedImage img, Sensitivity sensitivity) {
        int w = img.getWidth();
        int h = img.getHeight();
        int totalPixels = w * h;
        int colorPixels = 0;
        int threshold = sensitivity.diffThreshold;
        int[] row = new int[w];

        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int rgb = row[x];
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                if ((max - min) > threshold) {
                    colorPixels++;
                }
            }
        }

        boolean hasSignificantRatio = totalPixels > 0 && ((double) colorPixels / totalPixels) >= 0.0005;
        boolean isColor = colorPixels >= sensitivity.minColorPixels || (colorPixels >= 10 && hasSignificantRatio);
        double ratioPct = totalPixels == 0 ? 0.0 : Math.round((colorPixels * 10000.0) / totalPixels) / 100.0;
        return new PageAnalysis(pageNumber, isColor, colorPixels, totalPixels, ratioPct);
    }

    private byte[] buildSubDocument(PDDocument srcDoc, List<Integer> pageIndices) throws IOException {
        try (PDDocument outDoc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int idx : pageIndices) {
                PDPage imported = outDoc.importPage(srcDoc.getPage(idx));
                imported.setResources(srcDoc.getPage(idx).getResources());
            }
            outDoc.save(out);
            return out.toByteArray();
        }
    }
}
