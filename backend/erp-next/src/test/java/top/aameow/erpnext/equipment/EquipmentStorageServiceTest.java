package top.aameow.erpnext.equipment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class EquipmentStorageServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void storesValidImageAndPreventsPathTraversal() throws Exception {
        EquipmentStorageService storage = new EquipmentStorageService(tempDir.toString());
        MockMultipartFile file = new MockMultipartFile("file", "meter.jpg", "image/jpeg", new byte[]{1, 2, 3, 4});

        String savedName = storage.store(file);
        assertTrue(savedName.endsWith(".jpg"));
        assertTrue(Files.exists(tempDir.resolve(savedName)));

        EquipmentStorageService.StoredPhoto loaded = storage.load(savedName);
        assertEquals("image/jpeg", loaded.mediaType().toString());

        assertThrows(ResponseStatusException.class, () -> storage.load("../etc/passwd"));
        assertThrows(ResponseStatusException.class, () -> storage.load("..\\secret.jpg"));
    }

    @Test
    void rejectsOversizedOrUnsupportedFiles() {
        EquipmentStorageService storage = new EquipmentStorageService(tempDir.toString());
        MockMultipartFile badMime = new MockMultipartFile("file", "doc.pdf", "application/pdf", new byte[]{1, 2, 3});
        assertThrows(ResponseStatusException.class, () -> storage.store(badMime));

        byte[] tooLarge = new byte[(int) EquipmentStorageService.MAX_PHOTO_BYTES + 1];
        MockMultipartFile bigImage = new MockMultipartFile("file", "big.png", "image/png", tooLarge);
        assertThrows(ResponseStatusException.class, () -> storage.store(bigImage));
    }
}
