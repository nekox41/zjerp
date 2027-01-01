package top.aameow.erpnext.equipment;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/public/equipment")
public class PublicEquipmentController {
    private final EquipmentService equipmentService;
    private final EquipmentStorageService storageService;

    public PublicEquipmentController(EquipmentService equipmentService, EquipmentStorageService storageService) {
        this.equipmentService = equipmentService;
        this.storageService = storageService;
    }

    public record PublicBorrowRequest(String holderName, String note) {}
    public record PublicReturnRequest(String note) {}

    @GetMapping("/{qrToken}")
    public Map<String, Object> detail(@PathVariable String qrToken) {
        return equipmentService.getPublicByQrToken(qrToken);
    }

    @PostMapping("/{qrToken}/borrow")
    public Map<String, Object> borrow(@PathVariable String qrToken, @RequestBody PublicBorrowRequest request) {
        EquipmentController.validateBorrow(request.holderName(), request.note());
        return equipmentService.borrowByQrToken(qrToken, request.holderName(), request.note());
    }

    @PostMapping("/{qrToken}/return")
    public Map<String, Object> returnEquipment(
        @PathVariable String qrToken,
        @RequestBody(required = false) PublicReturnRequest request
    ) {
        String note = request == null ? null : request.note();
        EquipmentController.rejectNul(note);
        return equipmentService.returnByQrToken(qrToken, note);
    }

    @GetMapping("/photos/{fileName}")
    public ResponseEntity<InputStreamResource> photo(@PathVariable String fileName) throws IOException {
        EquipmentStorageService.StoredPhoto stored = storageService.load(fileName);
        long size = Files.size(stored.path());
        return ResponseEntity.ok()
            .contentType(stored.mediaType())
            .contentLength(size)
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .header("X-Content-Type-Options", "nosniff")
            .body(new InputStreamResource(Files.newInputStream(stored.path())));
    }
}
