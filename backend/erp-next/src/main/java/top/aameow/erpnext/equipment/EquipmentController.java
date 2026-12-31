package top.aameow.erpnext.equipment;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;

import java.math.BigInteger;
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
        rejectNul(q, type);
        return equipmentService.list(q, type, status);
    }

    @GetMapping("/next-code")
    public Map<String, String> nextCode() {
        return Map.of("equipmentCode", equipmentService.nextCode());
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody EquipmentSaveRequest request) {
        validateSave(request);
        return equipmentService.create(
            request.equipmentCode(),
            request.equipmentType(),
            request.photoPath(),
            request.remark()
        );
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody EquipmentSaveRequest request) {
        validateSave(request);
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
        validateBorrow(request.holderName(), request.note());
        return equipmentService.borrowById(id, request.holderName(), request.note(), operatorName(authentication));
    }

    @PostMapping("/{id}/return")
    public Map<String, Object> returnEquipment(
        @PathVariable long id,
        @RequestBody(required = false) ReturnRequest request,
        Authentication authentication
    ) {
        String note = request == null ? null : request.note();
        rejectNul(note);
        return equipmentService.returnById(id, note, operatorName(authentication));
    }

    @GetMapping("/{id}/logs")
    public Map<String, Object> logs(@PathVariable long id) {
        List<Map<String, Object>> logs = equipmentService.logsById(id);
        return Map.of("items", logs);
    }

    private static void validateSave(EquipmentSaveRequest request) {
        rejectNul(request.equipmentCode(), request.equipmentType(), request.remark());
        String code = request.equipmentCode() == null ? "" : request.equipmentCode().trim();
        // nextCode casts the numeric suffix to BIGINT and increments it.
        if (code.matches("ZJXFGJ-[0-9]{19,25}")
            && new BigInteger(code.substring(7)).compareTo(BigInteger.valueOf(Long.MAX_VALUE)) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "设备编号超出可用范围");
        }
    }

    static void validateBorrow(String holderName, String note) {
        rejectNul(holderName, note);
        if (holderName == null || holderName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入使用人姓名");
        }
    }

    static void rejectNul(String... values) {
        for (String value : values) {
            if (value != null && value.indexOf('\0') >= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "输入内容不能包含空字符");
            }
        }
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
