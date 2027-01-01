package top.aameow.erpnext.tools;

import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/tools/pdf-color-split")
public class ToolsController {
    private static final long MAX_PDF_BYTES = 100L * 1024 * 1024;
    private static final long JOB_TTL_SECONDS = 30 * 60;
    private static final int MAX_JOBS = 12;

    private final PdfColorSplitService splitService;
    private final Map<String, SplitJob> jobs = new ConcurrentHashMap<>();

    public ToolsController(PdfColorSplitService splitService) {
        this.splitService = splitService;
    }

    private record SplitJob(
        String id,
        long ownerId,
        String baseName,
        Path bwPath,
        long bwSize,
        Path colorPath,
        long colorSize,
        Instant expiresAt
    ) {}

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('workspace:read')")
    public Map<String, Object> splitPdf(
        @RequestPart("file") MultipartFile file,
        @RequestParam(defaultValue = "standard") String sensitivity,
        Authentication a
    ) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要分色的 PDF 文件");
        }
        if (file.getSize() > MAX_PDF_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF 文件不能超过 100MB");
        }
        String origName = cleanFilename(file.getOriginalFilename());
        if (!origName.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持上传 .pdf 文件");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "读取 PDF 文件失败");
        }

        PdfColorSplitService.Sensitivity sens = PdfColorSplitService.Sensitivity.parse(sensitivity);
        PdfColorSplitService.SplitResult result = splitService.split(bytes, sens);

        long ownerId = ((CurrentUser) a.getPrincipal()).id();
        String baseName = origName.replaceFirst("(?i)\\.pdf$", "");
        String jobId = stageResult(ownerId, baseName, result.bwPdfBytes(), result.colorPdfBytes());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.put("fileName", origName);
        out.put("sensitivity", sens.name().toLowerCase(Locale.ROOT));
        out.put("totalPages", result.totalPages());
        out.put("bwPageNumbers", result.bwPageNumbers());
        out.put("colorPageNumbers", result.colorPageNumbers());
        out.put("bwPageCount", result.bwPageNumbers().size());
        out.put("colorPageCount", result.colorPageNumbers().size());
        out.put("hasBw", result.bwPdfBytes() != null);
        out.put("hasColor", result.colorPdfBytes() != null);
        out.put("bwByteSize", result.bwPdfBytes() == null ? 0L : result.bwPdfBytes().length);
        out.put("colorByteSize", result.colorPdfBytes() == null ? 0L : result.colorPdfBytes().length);
        out.put("bwFileName", baseName + "_黑白页.pdf");
        out.put("colorFileName", baseName + "_彩色页.pdf");
        out.put("durationMs", result.durationMs());
        out.put("pages", result.pages());
        return out;
    }

    @GetMapping("/{jobId}/{kind}")
    @PreAuthorize("hasAuthority('workspace:read')")
    public ResponseEntity<byte[]> downloadPart(
        @PathVariable String jobId,
        @PathVariable String kind,
        @RequestParam(defaultValue = "false") boolean download,
        Authentication a
    ) {
        long ownerId = ((CurrentUser) a.getPrincipal()).id();
        SplitJob job = jobs.get(jobId);
        if (job == null || job.ownerId() != ownerId || !job.expiresAt().isAfter(Instant.now())) {
            if (job != null && job.ownerId() == ownerId) removeJob(jobId);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "分色结果已过期或不存在，请重新上传分色");
        }
        Path path;
        String fileName;
        if ("bw".equalsIgnoreCase(kind)) {
            path = job.bwPath();
            fileName = job.baseName() + "_黑白页.pdf";
        } else if ("color".equalsIgnoreCase(kind)) {
            path = job.colorPath();
            fileName = job.baseName() + "_彩色页.pdf";
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的文件类型");
        }
        if (path == null || !Files.isRegularFile(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该 PDF 不包含对应页面");
        }
        try {
            byte[] data = Files.readAllBytes(path);
            ContentDisposition disposition = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(fileName, StandardCharsets.UTF_8)
                .build();
            return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(data);
        } catch (java.nio.file.NoSuchFileException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "分色结果已过期或不存在，请重新上传分色");
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "读取生成 PDF 失败");
        }
    }

    private String stageResult(long ownerId, String baseName, byte[] bwBytes, byte[] colorBytes) {
        String id = UUID.randomUUID().toString();
        Path bwPath = null;
        Path colorPath = null;
        try {
            Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "zjerp-pdf-split");
            Files.createDirectories(dir);
            long bwSize = 0L;
            if (bwBytes != null) {
                bwPath = dir.resolve(id + "-bw.pdf");
                Files.write(bwPath, bwBytes);
                bwSize = bwBytes.length;
            }
            long colorSize = 0L;
            if (colorBytes != null) {
                colorPath = dir.resolve(id + "-color.pdf");
                Files.write(colorPath, colorBytes);
                colorSize = colorBytes.length;
            }
            synchronized (jobs) {
                evictExpired();
                while (jobs.size() >= MAX_JOBS) {
                    jobs.values().stream().min(Comparator.comparing(SplitJob::expiresAt))
                        .map(SplitJob::id).ifPresent(this::removeJob);
                }
                jobs.put(id, new SplitJob(id, ownerId, baseName, bwPath, bwSize, colorPath, colorSize, Instant.now().plusSeconds(JOB_TTL_SECONDS)));
            }
            return id;
        } catch (IOException e) {
            deletePart(bwPath);
            deletePart(colorPath);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "保存分色 PDF 失败");
        }
    }

    private void removeJob(String id) {
        SplitJob removed = jobs.remove(id);
        if (removed != null) {
            deletePart(removed.bwPath());
            deletePart(removed.colorPath());
        }
    }

    private static void deletePart(Path path) {
        if (path != null) try { Files.deleteIfExists(path); } catch (IOException ignored) {}
    }

    @jakarta.annotation.PreDestroy
    public void cleanup() {
        jobs.keySet().forEach(this::removeJob);
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 60000)
    public void evictExpired() {
        Instant now = Instant.now();
        jobs.values().stream()
            .filter(j -> j.expiresAt().isBefore(now))
            .map(SplitJob::id)
            .toList()
            .forEach(this::removeJob);
    }

    private static String cleanFilename(String raw) {
        if (raw == null || raw.isBlank()) return "document.pdf";
        String cleaned = raw.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        if (slash >= 0) cleaned = cleaned.substring(slash + 1);
        return cleaned.isBlank() ? "document.pdf" : cleaned;
    }
}
