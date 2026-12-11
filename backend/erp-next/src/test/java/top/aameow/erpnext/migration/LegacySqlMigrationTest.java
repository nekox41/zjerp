package top.aameow.erpnext.migration;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LegacySqlMigrationTest {

    @Test
    void parsesEscapedValuesExplicitAndImplicitInserts() {
        String sql = """
            -- Host: localhost    Database: server
            -- Server version\t9.6.0
            CREATE TABLE `zj_contract_maintenance` (
              `id` bigint NOT NULL AUTO_INCREMENT,
              `contract_id` varchar(64) DEFAULT NULL COMMENT '编号, 带逗号与(括号)',
              `contract_name` varchar(255) NOT NULL,
              `amount` decimal(18,4) DEFAULT NULL,
              PRIMARY KEY (`id`)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
            INSERT INTO `zj_contract_maintenance` VALUES (1,'ZJWB-2025-001','测试\\'项目\\n一',20000.00),(2,NULL,'第二\\\\项',NULL);
            CREATE TABLE `zj_employee` (
              `id` bigint NOT NULL,
              `name` varchar(100) NOT NULL
            ) ENGINE=InnoDB;
            INSERT INTO `zj_employee` (`name`, `id`) VALUES ('张工', 7);
            -- Dump completed on 2026-12-11 10:48:10
            """;

        LegacySqlParser.ParsedDump dump = LegacySqlParser.parse(sql.getBytes(StandardCharsets.UTF_8));
        assertEquals("server", dump.sourceDatabase());
        assertEquals("9.6.0", dump.serverVersion());
        assertEquals("2026-12-11 10:48:10", dump.dumpCompletedAt());

        List<Map<String, String>> contracts = dump.tables().get("zj_contract_maintenance");
        assertNotNull(contracts);
        assertEquals(2, contracts.size());
        assertEquals("ZJWB-2025-001", contracts.get(0).get("contract_id"));
        assertEquals("测试'项目\n一", contracts.get(0).get("contract_name"));
        assertNull(contracts.get(1).get("contract_id"));
        assertEquals("第二\\项", contracts.get(1).get("contract_name"));

        List<Map<String, String>> employees = dump.tables().get("zj_employee");
        assertEquals(1, employees.size());
        assertEquals("7", employees.get(0).get("id"));
        assertEquals("张工", employees.get(0).get("name"));
    }

    @Test
    void parsesExportedLegacyServerDumpWhenPresent() throws Exception {
        Path dumpPath = Path.of("/home/aa/projects/zjerp/backups/legacy_20261211/zjerp_server_full.sql");
        if (!Files.isRegularFile(dumpPath)) {
            return;
        }
        byte[] bytes = Files.readAllBytes(dumpPath);
        LegacySqlParser.ParsedDump dump = LegacySqlParser.parse(bytes);
        assertEquals("server", dump.sourceDatabase());
        assertEquals(324, dump.tables().get("zj_contract_maintenance").size());
        assertEquals(52, dump.tables().get("zj_contract_inspection").size());
        assertEquals(33, dump.tables().get("zj_contract_rating").size());
        assertEquals(2, dump.tables().get("zj_contract_assessment").size());
        assertEquals(7, dump.tables().get("zj_contract_other").size());
        assertEquals(612, dump.tables().get("zj_work_project").size());
        assertEquals(309, dump.tables().get("zj_wbcard").size());
        assertEquals(19, dump.tables().get("zj_employee").size());
        assertEquals(31, dump.tables().get("zj_intermediary").size());
        assertEquals(497, dump.tables().get("zj_project_document").size());
    }
}
