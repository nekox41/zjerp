package top.aameow.erpnext.equipment;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import top.aameow.erpnext.auth.CurrentUser;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/equipment")
@PreAuthorize("hasAuthority('workspace:read')")
public class EquipmentController {
    private final EquipmentService equipmentService;
    private final EquipmentStorageService storageService;

    public EquipmentController(EquipmentService equipmentService, EquipmentStorageService storageService) {
        this.equipmentService = equipmentService;
        this.storageService = storageService;
    }

    public record EquipmentSaveRequest(String equipmentCode, String equipmentType, String photoPath, String remark) {}
    public record BorrowRequest(String holderName, String note) {}
    public record ReturnRequest(String note) {}

    @GetMapping
    public Map<String, Object> list(
        @RequestParam(required = false) String q,
        @RequestParam(required = false) String type,
        @RequestParam(required = false) String status
    ) {
        return equipmentService.list(q, type, status);
    }

    @GetMapping("/next-code")
    public Map<String, String> nextCode() {
        return Map.of("equipmentCode", equipmentService.nextCode());
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody EquipmentSaveRequest request) {
        return equipmentService.create(
            request.equipmentCode(),
            request.equipmentType(),
            request.photoPath(),
            request.remark()
        );
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody EquipmentSaveRequest request) {
        return equipmentService.update(
            id,
            request.equipmentCode(),
            request.equipmentType(),
            request.photoPath(),
            request.remark()
        );
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id) {
        equipmentService.delete(id);
        return Map.of("deleted", true);
    }

    @PostMapping(value = "/upload-photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> uploadPhoto(@RequestPart("file") MultipartFile file) {
        String fileName = storageService.store(file);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("photoPath", fileName);
        res.put("photoUrl", "/api/public/equipment/photos/" + fileName);
        return res;
    }

    @PostMapping("/{id}/borrow")
    public Map<String, Object> borrow(
        @PathVariable long id,
        @RequestBody BorrowRequest request,
        Authentication authentication
    ) {
        return equipmentService.borrowById(id, request.holderName(), request.note(), operatorName(authentication));
    }

    @PostMapping("/{id}/return")
    public Map<String, Object> returnEquipment(
        @PathVariable long id,
        @RequestBody(required = false) ReturnRequest request,
        Authentication authentication
    ) {
        String note = request == null ? null : request.note();
        return equipmentService.returnById(id, note, operatorName(authentication));
    }

    @GetMapping("/{id}/logs")
    public Map<String, Object> logs(@PathVariable long id) {
        List<Map<String, Object>> logs = equipmentService.logsById(id);
        return Map.of("items", logs);
    }

    private static String operatorName(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            if (user.displayName() != null && !user.displayName().isBlank()) {
                return user.displayName();
            }
            return user.username();
        }
        return "系统用户";
    }
}
