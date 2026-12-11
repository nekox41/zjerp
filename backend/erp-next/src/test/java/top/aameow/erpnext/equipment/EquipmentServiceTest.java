package top.aameow.erpnext.equipment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EquipmentServiceTest {
    @TempDir
    Path tempDir;

    private JdbcTemplate jdbc;
    private EquipmentService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        EquipmentStorageService storage = new EquipmentStorageService(tempDir.toString());
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        };
        service = new EquipmentService(jdbc, storage, txManager, "http://zjxf.aameow.com:8089/");
    }

    @Test
    void formatsSequentialEquipmentCodesWithMinimumThreeDigits() {
        assertEquals("ZJXFGJ-001", EquipmentService.formatCode(1));
        assertEquals("ZJXFGJ-012", EquipmentService.formatCode(12));
        assertEquals("ZJXFGJ-999", EquipmentService.formatCode(999));
        assertEquals("ZJXFGJ-1000", EquipmentService.formatCode(1000));
        assertEquals("ZJXFGJ-1234", EquipmentService.formatCode(1234));

        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(0L, 999L);
        assertEquals("ZJXFGJ-001", service.nextCode());
        assertEquals("ZJXFGJ-1000", service.nextCode());
    }

    @Test
    void generatesEightCharQrTokenWithoutConfusingCharacters() {
        for (int i = 0; i < 100; i++) {
            String token = EquipmentService.generateQrToken();
            assertEquals(8, token.length());
            assertTrue(token.matches("^[23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz]{8}$"),
                "Unexpected character in token: " + token);
        }
    }

    @Test
    void retriesAutoCodeGenerationOnConcurrentInsertConflict() {
        when(jdbc.queryForObject(contains("MAX(CAST"), eq(Long.class))).thenReturn(0L, 1L);
        when(jdbc.queryForObject(contains("INSERT INTO equipment"), eq(Long.class), any(), any(), any(), any(), any()))
            .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint"))
            .thenReturn(2L);

        Map<String, Object> createdRow = row(2L, "ZJXFGJ-002", "Ab3Km9Pq", "照度计", "AVAILABLE", null);
        when(jdbc.queryForList(contains("FROM equipment WHERE id = ?"), eq(2L)))
            .thenReturn(List.of(createdRow));

        Map<String, Object> result = service.create(null, "照度计", null, "一楼库房");
        assertEquals("ZJXFGJ-002", result.get("equipmentCode"));
        assertEquals("http://zjxf.aameow.com:8089/e/Ab3Km9Pq", result.get("qrUrl"));
    }

    @Test
    void publicBorrowSucceedsAndRecordsSelfServiceOperator() {
        Map<String, Object> availableRow = row(10L, "ZJXFGJ-005", "Xy7Mn4Qp", "风速仪", "AVAILABLE", null);
        Map<String, Object> inUseRow = row(10L, "ZJXFGJ-005", "Xy7Mn4Qp", "风速仪", "IN_USE", "张三");

        when(jdbc.queryForList(contains("FROM equipment WHERE qr_token = ?"), eq("Xy7Mn4Qp")))
            .thenReturn(List.of(availableRow));
        when(jdbc.update(contains("SET status = 'IN_USE'"), eq("张三"), eq(10L)))
            .thenReturn(1);
        when(jdbc.queryForList(contains("FROM equipment WHERE id = ?"), eq(10L)))
            .thenReturn(List.of(inUseRow));
        when(jdbc.queryForList(contains("FROM equipment_borrow_log"), eq(10L), eq(5)))
            .thenReturn(List.of());

        Map<String, Object> result = service.borrowByQrToken("Xy7Mn4Qp", "  张三 ", "检测现场");
        assertEquals("IN_USE", result.get("status"));
        assertEquals("张三", result.get("currentHolderName"));

        verify(jdbc).update(
            contains("INSERT INTO equipment_borrow_log"),
            eq(10L), eq("张三"), eq("扫码自助"), eq("检测现场")
        );
    }

    @Test
    void publicBorrowRejectsWhenConcurrentlyBorrowed() {
        Map<String, Object> availableRow = row(10L, "ZJXFGJ-005", "Xy7Mn4Qp", "风速仪", "AVAILABLE", null);
        when(jdbc.queryForList(contains("FROM equipment WHERE qr_token = ?"), eq("Xy7Mn4Qp")))
            .thenReturn(List.of(availableRow));
        when(jdbc.update(contains("SET status = 'IN_USE'"), eq("李四"), eq(10L)))
            .thenReturn(0);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> service.borrowByQrToken("Xy7Mn4Qp", "李四", null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertTrue(ex.getReason().contains("已被他人借出"));
    }

    @Test
    void publicBorrowRejectsBlankHolderName() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> service.borrowByQrToken("Xy7Mn4Qp", "   ", null));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void publicReturnSucceedsAndRejectsDuplicateReturn() {
        Map<String, Object> inUseRow = row(10L, "ZJXFGJ-005", "Xy7Mn4Qp", "风速仪", "IN_USE", "张三");
        Map<String, Object> availableRow = row(10L, "ZJXFGJ-005", "Xy7Mn4Qp", "风速仪", "AVAILABLE", null);

        when(jdbc.queryForList(contains("FROM equipment WHERE qr_token = ?"), eq("Xy7Mn4Qp")))
            .thenReturn(List.of(inUseRow), List.of(availableRow));
        when(jdbc.update(contains("SET status = 'AVAILABLE'"), eq(10L)))
            .thenReturn(1, 0);
        when(jdbc.queryForList(contains("FROM equipment WHERE id = ?"), eq(10L)))
            .thenReturn(List.of(availableRow));
        when(jdbc.queryForList(contains("FROM equipment_borrow_log"), eq(10L), eq(5)))
            .thenReturn(List.of());

        Map<String, Object> result = service.returnByQrToken("Xy7Mn4Qp", "完好归还");
        assertEquals("AVAILABLE", result.get("status"));
        assertNull(result.get("currentHolderName"));
        verify(jdbc).update(
            contains("INSERT INTO equipment_borrow_log"),
            eq(10L), eq("张三"), eq("扫码自助"), eq("完好归还")
        );

        ResponseStatusException dup = assertThrows(ResponseStatusException.class,
            () -> service.returnByQrToken("Xy7Mn4Qp", null));
        assertEquals(HttpStatus.CONFLICT, dup.getStatusCode());
        assertTrue(dup.getReason().contains("无需重复归还"));
    }

    private static Map<String, Object> row(
        long id, String code, String token, String type, String status, String holder
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("equipment_code", code);
        map.put("qr_token", token);
        map.put("equipment_type", type);
        map.put("status", status);
        map.put("current_holder_name", holder);
        map.put("borrowed_at", holder == null ? null : Timestamp.from(Instant.now()));
        map.put("photo_path", null);
        map.put("remark", null);
        map.put("created_at", Timestamp.from(Instant.now()));
        map.put("updated_at", Timestamp.from(Instant.now()));
        return map;
    }
}
