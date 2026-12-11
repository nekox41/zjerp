package top.aameow.erpnext.equipment;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;

/**
 * Direct backend fallback for short QR links (/e/{qrToken}) when accessed
 * without Nginx SPA rewrite.
 */
@RestController
public class EquipmentShortLinkController {
    @GetMapping("/e/{qrToken}")
    public ResponseEntity<Void> redirectToScanPage(@PathVariable String qrToken) {
        if (qrToken == null || !qrToken.matches("^[A-Za-z0-9]{4,16}$")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该设备");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(URI.create("/next.html?e=" + qrToken));
        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }
}
