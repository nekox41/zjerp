package top.aameow.erpnext.equipment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * External file storage for equipment photos with strict extension, MIME type,
 * size, and path-traversal validation.
 */
@Service
public class EquipmentStorageService {
    static final long MAX_PHOTO_BYTES = 5L * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");
    private static final Map<String, String> MIME_TO_EXT = Map.of(
        "image/jpeg", "jpg",
        "image/jpg", "jpg",
        "image/png", "png",
        "image/webp", "webp"
    );
    private static final Pattern SAFE_FILENAME = Pattern.compile("^[A-Za-z0-9_-]+\\.(jpg|jpeg|png|webp)$");

    private final Path uploadRoot;

    public EquipmentStorageService(@Value("${app.upload-dir:./uploads/equipment}") String uploadDir) {
        this.uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.uploadRoot);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建设备照片存储目录: " + this.uploadRoot, e);
        }
    }

    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要上传的设备照片");
        }
        if (file.getSize() > MAX_PHOTO_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "设备照片大小不能超过 5MB");
        }

        String contentType = file.getContentType();
        String normalizedMime = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String extFromMime = MIME_TO_EXT.get(normalizedMime);
        if (extFromMime == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持 JPG、PNG、WEBP 格式的图片");
        }

        String ext = extractAllowedExtension(file.getOriginalFilename());
        if (ext == null) {
            ext = extFromMime;
        }

        String fileName = UUID.randomUUID() + "." + ext;
        Path target = resolveSafe(fileName);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "保存设备照片失败");
        }
        return fileName;
    }

    public StoredPhoto load(String fileName) {
        Path target = resolveSafe(fileName);
        if (!Files.isRegularFile(target)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "设备照片不存在");
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        MediaType mediaType = MediaType.IMAGE_JPEG;
        if (lower.endsWith(".png")) {
            mediaType = MediaType.IMAGE_PNG;
        } else if (lower.endsWith(".webp")) {
            mediaType = MediaType.parseMediaType("image/webp");
        }
        return new StoredPhoto(target, mediaType);
    }

    public void deleteQuietly(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return;
        }
        try {
            Path target = resolveSafe(fileName);
            Files.deleteIfExists(target);
        } catch (RuntimeException | IOException ignored) {
            // Best-effort cleanup for obsolete equipment photos.
        }
    }

    public boolean isValidFileName(String fileName) {
        return fileName != null && SAFE_FILENAME.matcher(fileName).matches();
    }

    private Path resolveSafe(String fileName) {
        if (!isValidFileName(fileName)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "非法的文件名");
        }
        Path resolved = uploadRoot.resolve(fileName).normalize();
        if (!resolved.startsWith(uploadRoot) || !resolved.getParent().equals(uploadRoot)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "非法的文件路径");
        }
        return resolved;
    }

    private static String extractAllowedExtension(String originalFilename) {
        if (originalFilename == null) {
            return null;
        }
        int dot = originalFilename.lastIndexOf('.');
        if (dot < 0 || dot == originalFilename.length() - 1) {
            return null;
        }
        String ext = originalFilename.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
        return ALLOWED_EXTENSIONS.contains(ext) ? ext : null;
    }

    public record StoredPhoto(Path path, MediaType mediaType) {}
}
