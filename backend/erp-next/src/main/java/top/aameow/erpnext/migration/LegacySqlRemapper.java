package top.aameow.erpnext.migration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.aameow.erpnext.business.BusinessNumberPool;
import top.aameow.erpnext.business.MaintenanceCardRenderer;
import top.aameow.erpnext.files.PrivateFileStorage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Analyzes and executes idempotent, transactional remapping of legacy MySQL SQL dumps into erp_next PostgreSQL tables. */
@Service
public class LegacySqlRemapper {
    public static final String SOURCE_NAMESPACE = "legacy_sql";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Map<String, String> CONTRACT_TABLE_SERVICE_TYPE = Map.of(
        "zj_contract_maintenance", "maintenance",
        "zj_contract_inspection", "fire_inspection",
        "zj_contract_rating", "fire_assessment",
        "zj_contract_assessment", "fire_evaluation",
        "zj_contract_other", "other"
    );
    private static final Map<String, String> LEGACY_CODE_TO_SERVICE = Map.of(
        "WB", "maintenance",
        "JC", "fire_inspection",
        "PD", "fire_assessment",
        "PG", "fire_evaluation",
        "QT", "other"
    );
    private static final Map<String, String> SERVICE_TO_SHORT_CODE = Map.of(
        "maintenance", "WB",
        "fire_inspection", "JC",
        "fire_assessment", "PD",
        "fire_evaluation", "PG",
        "other", "QT"
    );

    private static final Set<String> MAPPED_TABLES = Set.of(
        "sys_user", "zj_employee", "zj_intermediary",
        "zj_contract_maintenance", "zj_contract_inspection", "zj_contract_rating", "zj_contract_assessment", "zj_contract_other",
        "zj_work_project", "zj_wbcard", "zj_wbcard_number", "zj_project_material", "zj_project_document",
        "zjerp_wbcard_phone", "zj_wbcard_sequence", "zj_work_project_sequence"
    );
    private static final Set<String> REFERENCE_TABLES = Set.of(
        "sys_role", "sys_user_role", "zj_report", "zj_wbcard_material", "sys_file", "zj_contract_identity",
        "zj_work_project_number", "zj_work_project_legacy", "zj_contract_legacy_20261028", "zj_project_code"
    );

    private final JdbcTemplate jdbc;
    private final PrivateFileStorage storage;
    private final PasswordEncoder passwordEncoder;

    public LegacySqlRemapper(JdbcTemplate jdbc, PrivateFileStorage storage, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.passwordEncoder = passwordEncoder;
    }

    public record MigrationOptions(
        boolean migrateUsers,
        boolean autoCreateMaintenanceProjects,
        boolean syncMaintenanceCards,
        boolean syncLegacyDocuments,
        boolean syncNumberPools
    ) {
        public static MigrationOptions defaults() {
            return new MigrationOptions(true, true, true, true, true);
        }

        public String decisionSha256() {
            String raw = "users=" + migrateUsers
                + "|autoMaintenance=" + autoCreateMaintenanceProjects
                + "|cards=" + syncMaintenanceCards
                + "|docs=" + syncLegacyDocuments
                + "|pools=" + syncNumberPools;
            return LegacySqlParser.sha256Hex(raw.getBytes(StandardCharsets.UTF_8));
        }
    }

    public Map<String, Object> analyze(LegacySqlParser.ParsedDump dump, MigrationOptions opts, String fileName) {
        LocalDate today = LocalDate.now(SHANGHAI);
        List<Map<String, Object>> tableInventory = buildTableInventory(dump);
        Map<String, Map<String, String>> contracts = collectAllContracts(dump);
        List<Map<String, String>> projects = rows(dump, "zj_work_project");
        List<Map<String, String>> employees = rows(dump, "zj_employee");
        List<Map<String, String>> partners = rows(dump, "zj_intermediary");
        List<Map<String, String>> cards = rows(dump, "zj_wbcard");
        List<Map<String, String>> docs = rows(dump, "zj_project_document");
        List<Map<String, String>> phones = rows(dump, "zjerp_wbcard_phone");

        Set<String> existingMappedKeys = loadExistingMappedKeys();

        int matchedCards = countCardMatches(dump, contracts, projects);
        int linkedMaintenanceContractIds = countMaintenanceContractsWithWorkProject(contracts, projects);
        int autoMaintenanceCount = opts.autoCreateMaintenanceProjects()
            ? Math.max(0, rows(dump, "zj_contract_maintenance").size() - linkedMaintenanceContractIds)
            : 0;

        Set<String> distinctCustomers = new LinkedHashSet<>();
        for (Map<String, String> p : projects) {
            String c = trimToNull(p.get("client_name"));
            if (c != null) distinctCustomers.add(c);
        }

        int eligibleUsers = countEligibleUsers(dump);
        List<Map<String, Object>> warnings = collectWarnings(dump, contracts, projects, employees, cards);
        List<Map<String, Object>> plan = buildMappingPlan(
            eligibleUsers, employees, partners, distinctCustomers, contracts, projects,
            autoMaintenanceCount, cards, matchedCards, docs, phones, existingMappedKeys, opts
        );
        Map<String, Object> samples = buildSamples(dump, contracts, projects, employees, cards, today);

        List<Map<String, Object>> prevRuns = jdbc.queryForList(
            "SELECT id, created_at FROM erp_legacy_migration_run WHERE source_namespace=? AND archive_sha256=? ORDER BY id DESC LIMIT 1",
            SOURCE_NAMESPACE, dump.sha256());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("fileName", fileName);
        res.put("byteSize", dump.byteSize());
        res.put("archiveSha256", dump.sha256());
        res.put("decisionSha256", opts.decisionSha256());
        res.put("sourceDatabase", dump.sourceDatabase());
        res.put("serverVersion", dump.serverVersion());
        res.put("dumpCompletedAt", dump.dumpCompletedAt());
        res.put("alreadyMigratedBefore", !prevRuns.isEmpty());
        res.put("previousRun", prevRuns.isEmpty() ? null : prevRuns.get(0));
        res.put("tableCount", dump.tableColumns().size());
        res.put("totalSourceRows", dump.tables().values().stream().mapToInt(List::size).sum());
        res.put("tables", tableInventory);
        res.put("mappingPlan", plan);
        res.put("warnings", warnings);
        res.put("samples", samples);
        res.put("options", Map.of(
            "migrateUsers", opts.migrateUsers(),
            "autoCreateMaintenanceProjects", opts.autoCreateMaintenanceProjects(),
            "syncMaintenanceCards", opts.syncMaintenanceCards(),
            "syncLegacyDocuments", opts.syncLegacyDocuments(),
            "syncNumberPools", opts.syncNumberPools()
        ));
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> execute(LegacySqlParser.ParsedDump dump, MigrationOptions opts, long actorId, String fileName) {
        long startedAt = System.currentTimeMillis();
        LocalDate today = LocalDate.now(SHANGHAI);
        List<String> createdStorageKeys = new ArrayList<>();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        for (String key : createdStorageKeys) {
                            storage.deleteQuietly(key);
                        }
                    }
                }
            });
        }

        String archiveSha = dump.sha256();
        String decisionSha = opts.decisionSha256();
        // A partner merge may redirect multiple source keys to the surviving archive.
        // Take the same lock before reading IDs; a stale import must not recreate its source.
        jdbc.execute("LOCK TABLE erp_legacy_migration_map IN SHARE ROW EXCLUSIVE MODE");
        Map<String, Long> existingMap = loadExistingMapTargets();
        Stats stats = new Stats();

        // 1. Collect auxiliary phone lookups from zjerp_wbcard_phone and sys_user
        Map<String, String> nameToPhone = new LinkedHashMap<>();
        for (Map<String, String> r : rows(dump, "zjerp_wbcard_phone")) {
            String name = trimToNull(r.get("name"));
            String phone = trimToNull(r.get("phone"));
            if (name != null && phone != null) nameToPhone.putIfAbsent(name, phone);
        }
        Map<String, String> userPhoneById = new LinkedHashMap<>();
        for (Map<String, String> u : rows(dump, "sys_user")) {
            String uid = trimToNull(u.get("user_id"));
            String phone = trimToNull(u.get("phonenumber"));
            if (uid != null && phone != null) userPhoneById.put(uid, phone);
        }

        // Identify employees referenced as project leaders / technical leads
        Set<String> leaderEmployeeIds = new HashSet<>();
        for (Map<String, String> p : rows(dump, "zj_work_project")) {
            String l = trimToNull(p.get("leader_employee_id"));
            String t = trimToNull(p.get("technical_employee_id"));
            if (l != null) leaderEmployeeIds.add(l);
            if (t != null) leaderEmployeeIds.add(t);
        }

        // 1b. Migrate Legacy Login Accounts (sys_user -> erp_identity + erp_identity_role, password initialized to 123456)
        if (opts.migrateUsers()) {
            migrateLegacyUsers(dump, existingMap, stats, decisionSha, archiveSha);
        }

        // 2. Migrate Employees (zj_employee -> erp_employee)
        Map<String, Long> employeeIdMap = new LinkedHashMap<>();
        Map<String, Long> employeeByName = loadExistingNameMap("SELECT id, full_name FROM erp_employee", "full_name");
        Map<Long, String> employeePhoneById = new LinkedHashMap<>();
        for (Map<String, String> e : rows(dump, "zj_employee")) {
            String legacyId = trimToNull(e.get("id"));
            String name = truncate(nonBlank(e.get("name"), "员工-" + legacyId), 200);
            if (legacyId == null) continue;
            String rawType = trimToNull(e.get("employee_type"));
            String empType = ("工程师".equals(rawType) || leaderEmployeeIds.contains(legacyId)) ? "engineer" : "operator";
            String status = "1".equals(trimToNull(e.get("active"))) ? "active" : "inactive";
            String phone = nameToPhone.get(name);
            if (phone == null && trimToNull(e.get("source_user_id")) != null) {
                phone = userPhoneById.get(trimToNull(e.get("source_user_id")));
            }
            phone = truncate(phone, 40);

            Long targetId = existingMap.get(mapKey("zj_employee", legacyId));
            if (targetId != null && rowExists("erp_employee", targetId)) {
                if (phone != null) {
                    jdbc.update("UPDATE erp_employee SET phone=COALESCE(phone,?), employee_type=?, status=? WHERE id=?",
                        phone, empType, status, targetId);
                }
                stats.inc("erp_employee", "reused");
            } else if (employeeByName.containsKey(name)) {
                targetId = employeeByName.get(name);
                if (phone != null) {
                    jdbc.update("UPDATE erp_employee SET phone=COALESCE(phone,?) WHERE id=?", phone, targetId);
                }
                recordMapping("zj_employee", legacyId, rowSha(e), decisionSha, "erp_employee", targetId, archiveSha);
                stats.inc("erp_employee", "matched");
            } else {
                jdbc.update("""
                    INSERT INTO erp_employee(full_name, employee_type, phone, status)
                    VALUES(?,?,?,?)
                    """, name, empType, phone, status);
                targetId = lastId();
                employeeByName.put(name, targetId);
                recordMapping("zj_employee", legacyId, rowSha(e), decisionSha, "erp_employee", targetId, archiveSha);
                stats.inc("erp_employee", "inserted");
            }
            employeeIdMap.put(legacyId, targetId);
            if (phone != null) employeePhoneById.put(targetId, phone);
        }

        // 3. Migrate Maintenance Contacts (zjerp_wbcard_phone -> erp_maintenance_contact)
        for (Map<String, String> c : rows(dump, "zjerp_wbcard_phone")) {
            String legacyId = trimToNull(c.get("id"));
            String name = truncate(trimToNull(c.get("name")), 100);
            String phone = truncate(trimToNull(c.get("phone")), 50);
            if (legacyId == null || name == null || phone == null) continue;
            Long targetId = existingMap.get(mapKey("zjerp_wbcard_phone", legacyId));
            if (targetId != null && rowExists("erp_maintenance_contact", targetId)) {
                stats.inc("erp_maintenance_contact", "reused");
                continue;
            }
            List<Long> found = jdbc.queryForList("SELECT id FROM erp_maintenance_contact WHERE name=? AND phone=? LIMIT 1", Long.class, name, phone);
            if (!found.isEmpty()) {
                targetId = found.get(0);
                stats.inc("erp_maintenance_contact", "matched");
            } else {
                jdbc.update("INSERT INTO erp_maintenance_contact(name, phone, active) VALUES(?,?,TRUE)", name, phone);
                targetId = lastId();
                stats.inc("erp_maintenance_contact", "inserted");
            }
            recordMapping("zjerp_wbcard_phone", legacyId, rowSha(c), decisionSha, "erp_maintenance_contact", targetId, archiveSha);
        }

        // 4. Migrate Partners (zj_intermediary -> erp_partner)
        Map<String, Long> partnerIdMap = new LinkedHashMap<>();
        Map<String, Long> partnerByName = loadExistingNameMap("SELECT id, name FROM erp_partner", "name");
        for (Map<String, String> p : rows(dump, "zj_intermediary")) {
            String legacyId = trimToNull(p.get("id"));
            String name = truncate(trimToNull(p.get("name")), 240);
            if (legacyId == null || name == null) continue;
            String contact = buildPartnerContact(p);
            Long targetId = existingMap.get(mapKey("zj_intermediary", legacyId));
            if (targetId != null && rowExists("erp_partner", targetId)) {
                stats.inc("erp_partner", "reused");
            } else if (partnerByName.containsKey(name)) {
                targetId = partnerByName.get(name);
                if (contact != null) {
                    jdbc.update("UPDATE erp_partner SET contact=COALESCE(contact,?) WHERE id=?", contact, targetId);
                }
                recordMapping("zj_intermediary", legacyId, rowSha(p), decisionSha, "erp_partner", targetId, archiveSha);
                stats.inc("erp_partner", "matched");
            } else {
                jdbc.update("INSERT INTO erp_partner(name, contact, region) VALUES(?,?,NULL)", name, contact);
                targetId = lastId();
                partnerByName.put(name, targetId);
                recordMapping("zj_intermediary", legacyId, rowSha(p), decisionSha, "erp_partner", targetId, archiveSha);
                stats.inc("erp_partner", "inserted");
            }
            partnerIdMap.put(legacyId, targetId);
        }

        // 5. Migrate Contracts (zj_contract_* -> erp_contract + erp_contract_service + erp_contract_partner)
        Set<String> usedContractNos = new HashSet<>(jdbc.queryForList("SELECT contract_no FROM erp_contract", String.class));
        // Pass 1: preserve conforming contract numbers and seed new pool high-water mark before allocating pool numbers
        Map<String, String> preAssignedContractNos = new LinkedHashMap<>();
        for (var entry : CONTRACT_TABLE_SERVICE_TYPE.entrySet()) {
            String table = entry.getKey();
            String serviceType = entry.getValue();
            for (Map<String, String> c : rows(dump, table)) {
                String legacyId = trimToNull(c.get("id"));
                if (legacyId == null) continue;
                Long existingTargetId = existingMap.get(mapKey(table, legacyId));
                if (existingTargetId != null && rowExists("erp_contract", existingTargetId)) continue;
                String rawNo = cleanLegacyNo(c.get("contract_id"));
                if (isConformingContractNo(rawNo, serviceType) && !usedContractNos.contains(rawNo)) {
                    preAssignedContractNos.put(table + ":" + legacyId, rawNo);
                    usedContractNos.add(rawNo);
                    seedPoolFromConformingNumber(rawNo, serviceType);
                }
            }
        }

        Map<String, Long> contractIdMap = new LinkedHashMap<>();
        Map<String, ContractMeta> contractMetaByLegacyId = new LinkedHashMap<>();
        Map<String, ContractMeta> maintenanceContractMetaByNormName = new LinkedHashMap<>();
        BusinessNumberPool.BatchAllocator contractAllocator = new BusinessNumberPool.BatchAllocator(
            jdbc, today.getYear(), today.getMonthValue(), usedContractNos);

        for (var entry : CONTRACT_TABLE_SERVICE_TYPE.entrySet()) {
            String table = entry.getKey();
            String serviceType = entry.getValue();
            for (Map<String, String> c : rows(dump, table)) {
                String legacyId = trimToNull(c.get("id"));
                if (legacyId == null) continue;
                String rawNo = cleanLegacyNo(c.get("contract_id"));
                String title = truncate(nonBlank(c.get("contract_name"), "未命名合同-" + legacyId), 240);
                LocalDate start = parseDate(c.get("start_time"));
                LocalDate end = parseDate(c.get("end_time"));
                LocalDate signed = parseDate(c.get("create_time"));
                BigDecimal amount = parseAmount(c.get("amount"));
                String status = (end != null && end.isBefore(today)) ? "completed" : "active";
                String managerName = trimToNull(c.get("manager"));
                Long ownerEmpId = managerName != null ? employeeByName.get(managerName) : null;

                Long partnerId = null;
                String ownership = trimToNull(c.get("ownership"));
                String interId = trimToNull(c.get("intermediary_id"));
                if (interId != null && partnerIdMap.containsKey(interId)) {
                    partnerId = partnerIdMap.get(interId);
                } else if ("intermediary".equalsIgnoreCase(ownership) && managerName != null && !"公司".equals(managerName)) {
                    partnerId = partnerByName.get(managerName);
                }
                String signingSource = partnerId != null ? "partner" : "direct";

                StringBuilder noteBuf = new StringBuilder();
                noteBuf.append("由旧版 SQL 迁移（原表：").append(table).append(" #").append(legacyId);
                if (ownership != null) noteBuf.append("，归属：").append(ownership);
                if (managerName != null) noteBuf.append("，经办/负责人：").append(managerName);
                noteBuf.append("）");
                String rem = trimToNull(c.get("remark"));
                if (rem != null) noteBuf.append("\n").append(rem);
                String cf = trimToNull(c.get("contract_file"));
                if (cf != null) noteBuf.append("\n原合同附件路径：").append(cf);

                Long targetId = existingMap.get(mapKey(table, legacyId));
                String assignedNo;
                String externalNo = null;
                if (targetId != null && rowExists("erp_contract", targetId)) {
                    Map<String, Object> existingRow = jdbc.queryForMap("SELECT contract_no, external_contract_no FROM erp_contract WHERE id=?", targetId);
                    assignedNo = Objects.toString(existingRow.get("contract_no"), "");
                    externalNo = trimToNull(existingRow.get("external_contract_no") == null ? null : existingRow.get("external_contract_no").toString());
                    jdbc.update("""
                        UPDATE erp_contract
                        SET title=?, starts_on=COALESCE(starts_on,?), ends_on=COALESCE(ends_on,?),
                            signed_on=COALESCE(signed_on,?), amount=?, status=?, signing_source=?,
                            owner_employee_id=COALESCE(owner_employee_id,?)
                        WHERE id=?
                        """, title, toSqlDate(start), toSqlDate(end), toSqlDate(signed), amount, status, signingSource, ownerEmpId, targetId);
                    stats.inc("erp_contract", "reused");
                } else {
                    String pre = preAssignedContractNos.get(table + ":" + legacyId);
                    if (pre != null) {
                        assignedNo = pre;
                    } else {
                        externalNo = truncate(rawNo, 160);
                        assignedNo = contractAllocator.allocateNew(serviceType);
                    }
                    jdbc.update("""
                        INSERT INTO erp_contract(
                          contract_no, external_contract_no, title, customer_id, contract_type,
                          service_type, amount, currency, signed_on, starts_on, ends_on, status,
                          owner_employee_id, notes, signing_source, partner_share_percent
                        ) VALUES(?,?,?,NULL,?,?,?,'CNY',?,?,?,?,?,?,?,?)
                        """, assignedNo, externalNo, title, truncate(c.get("contract_type"), 60),
                        serviceType, amount, toSqlDate(signed), toSqlDate(start), toSqlDate(end),
                        status, ownerEmpId, noteBuf.toString(), signingSource, partnerId != null ? BigDecimal.ZERO : null);
                    targetId = lastId();
                    usedContractNos.add(assignedNo);
                    recordMapping(table, legacyId, rowSha(c), decisionSha, "erp_contract", targetId, archiveSha);
                    stats.inc("erp_contract", "inserted");
                }

                jdbc.update("INSERT INTO erp_contract_service(contract_id, service_type) VALUES(?,?) ON CONFLICT (contract_id, service_type) DO NOTHING",
                    targetId, serviceType);
                if (partnerId != null) {
                    jdbc.update("""
                        INSERT INTO erp_contract_partner(contract_id, partner_id, share_percent, notes)
                        VALUES(?,?,0,'由旧版合同归属迁入')
                        ON CONFLICT (contract_id, partner_id) DO NOTHING
                        """, targetId, partnerId);
                }

                ContractMeta meta = new ContractMeta(targetId, legacyId, serviceType, assignedNo, externalNo, title, start, end, status, ownerEmpId, managerName);
                contractIdMap.put(legacyId, targetId);
                contractMetaByLegacyId.put(legacyId, meta);
                if ("maintenance".equals(serviceType)) {
                    maintenanceContractMetaByNormName.putIfAbsent(normalizeTitle(title), meta);
                }
            }
        }
        contractAllocator.flush();

        // 6. Migrate Projects (zj_work_project -> erp_project + erp_customer + erp_contract_project + erp_maintenance_project)
        seedLegacySequenceRows(dump);
        Set<String> usedProjectNos = new HashSet<>(jdbc.queryForList("SELECT project_no FROM erp_project", String.class));
        Map<String, String> preAssignedProjectNos = new LinkedHashMap<>();
        for (Map<String, String> p : rows(dump, "zj_work_project")) {
            String legacyId = trimToNull(p.get("id"));
            if (legacyId == null) continue;
            Long existingTargetId = existingMap.get(mapKey("zj_work_project", legacyId));
            if (existingTargetId != null && rowExists("erp_project", existingTargetId)) continue;
            String serviceType = LEGACY_CODE_TO_SERVICE.getOrDefault(trimToNull(p.get("project_type")), "other");
            String rawNo = cleanLegacyNo(p.get("project_no"));
            if (isConformingProjectNo(rawNo, serviceType) && !usedProjectNos.contains(rawNo)) {
                preAssignedProjectNos.put(legacyId, rawNo);
                usedProjectNos.add(rawNo);
                seedPoolFromConformingNumber(rawNo, serviceType);
            }
        }
        BusinessNumberPool.BatchAllocator projectAllocator = new BusinessNumberPool.BatchAllocator(
            jdbc, today.getYear(), today.getMonthValue(), usedProjectNos);

        Map<String, Long> customerByName = loadExistingNameMap("SELECT id, name FROM erp_customer", "name");
        Map<String, Long> projectIdMap = new LinkedHashMap<>();
        Map<Long, ProjectMeta> maintenanceProjects = new LinkedHashMap<>();
        Map<String, ProjectMeta> maintenanceByNormName = new LinkedHashMap<>();
        Set<Long> maintenanceContractsWithProject = new HashSet<>();

        for (Map<String, String> p : rows(dump, "zj_work_project")) {
            String legacyId = trimToNull(p.get("id"));
            if (legacyId == null) continue;
            String rawType = trimToNull(p.get("project_type"));
            String serviceType = LEGACY_CODE_TO_SERVICE.getOrDefault(rawType, "other");
            String name = truncate(nonBlank(p.get("project_name"), nonBlank(p.get("project_no"), "历史项目-" + legacyId)), 240);
            String rawNo = trimToNull(p.get("project_no"));
            Long contractId = null;
            String legacyContractId = trimToNull(p.get("contract_id"));
            if (legacyContractId != null) {
                contractId = contractIdMap.get(legacyContractId);
            }

            // Optional customer creation if client_name exists
            Long customerId = null;
            String clientName = truncate(trimToNull(p.get("client_name")), 240);
            if (clientName != null) {
                customerId = customerByName.get(clientName);
                if (customerId == null) {
                    jdbc.update("INSERT INTO erp_customer(name, address, status) VALUES(?,?,'active')",
                        clientName, truncate(trimToNull(p.get("site_address")), 500));
                    customerId = lastId();
                    customerByName.put(clientName, customerId);
                    stats.inc("erp_customer", "inserted");
                    String contactName = truncate(trimToNull(p.get("contact_name")), 160);
                    String contactPhone = truncate(trimToNull(p.get("contact_phone")), 40);
                    if (contactName != null || contactPhone != null) {
                        jdbc.update("INSERT INTO erp_customer_contact(customer_id, name, phone, is_primary) VALUES(?,?,?,TRUE)",
                            customerId, nonBlank(contactName, "联系人"), contactPhone);
                    }
                }
            }

            Long managerEmpId = mapEmployeeId(p.get("leader_employee_id"), employeeIdMap);
            Long techEmpId = mapEmployeeId(p.get("technical_employee_id"), employeeIdMap);
            LocalDate start = parseDate(p.get("start_date"));
            LocalDate end = parseDate(p.get("end_date"));
            if (contractId != null && legacyContractId != null && contractMetaByLegacyId.containsKey(legacyContractId)) {
                ContractMeta cm = contractMetaByLegacyId.get(legacyContractId);
                if (start == null) start = cm.startsOn();
                if (end == null) end = cm.endsOn();
                if (customerId != null) {
                    jdbc.update("UPDATE erp_contract SET customer_id=COALESCE(customer_id,?) WHERE id=?", customerId, contractId);
                }
            }

            String status = computeProjectStatus(start, end);
            String desc = buildProjectDescription(p);

            Long targetId = existingMap.get(mapKey("zj_work_project", legacyId));
            String assignedNo;
            if (targetId != null && rowExists("erp_project", targetId)) {
                assignedNo = jdbc.queryForObject("SELECT project_no FROM erp_project WHERE id=?", String.class, targetId);
                jdbc.update("""
                    UPDATE erp_project
                    SET name=?, contract_id=COALESCE(contract_id,?), customer_id=COALESCE(customer_id,?),
                        manager_employee_id=COALESCE(manager_employee_id,?),
                        technical_lead_employee_id=COALESCE(technical_lead_employee_id,?),
                        planned_start=COALESCE(planned_start,?), planned_end=COALESCE(planned_end,?), status=?
                    WHERE id=?
                    """, name, contractId, customerId, managerEmpId, techEmpId, toSqlDate(start), toSqlDate(end), status, targetId);
                stats.inc("erp_project", "reused");
            } else {
                String pre = preAssignedProjectNos.get(legacyId);
                String externalProjNo = null;
                if (pre != null) {
                    assignedNo = pre;
                } else {
                    externalProjNo = truncate(cleanLegacyNo(rawNo), 160);
                    assignedNo = projectAllocator.allocateNew(serviceType);
                }
                jdbc.update("""
                    INSERT INTO erp_project(
                      project_no, external_project_no, name, contract_id, customer_id, description,
                      manager_employee_id, technical_lead_employee_id,
                      planned_start, planned_end, progress, status, service_type, auto_from_contract
                    ) VALUES(?,?,?,?,?,?,?,?,?,?,0,?,?,FALSE)
                    """, assignedNo, externalProjNo, name, contractId, customerId, desc,
                    managerEmpId, techEmpId, toSqlDate(start), toSqlDate(end), status, serviceType);
                targetId = lastId();
                usedProjectNos.add(assignedNo);
                recordMapping("zj_work_project", legacyId, rowSha(p), decisionSha, "erp_project", targetId, archiveSha);
                stats.inc("erp_project", "inserted");
            }

            if (contractId != null) {
                jdbc.update("INSERT INTO erp_contract_project(contract_id, project_id, relation_type) VALUES(?,?,'service') ON CONFLICT DO NOTHING",
                    contractId, targetId);
                if ("maintenance".equals(serviceType)) {
                    maintenanceContractsWithProject.add(contractId);
                }
            }
            if ("maintenance".equals(serviceType)) {
                jdbc.update("""
                    INSERT INTO erp_maintenance_project(project_id, current_contract_id, updated_by)
                    VALUES(?,?,?)
                    ON CONFLICT (project_id) DO UPDATE SET current_contract_id=COALESCE(erp_maintenance_project.current_contract_id, EXCLUDED.current_contract_id)
                    """, targetId, contractId, actorId);
                ProjectMeta pm = new ProjectMeta(targetId, contractId, assignedNo, name, start, end, managerEmpId);
                maintenanceProjects.put(targetId, pm);
                maintenanceByNormName.putIfAbsent(normalizeTitle(name), pm);
            }
            projectIdMap.put(legacyId, targetId);
        }

        // 7. Auto-create Maintenance Projects for unlinked zj_contract_maintenance contracts (when enabled)
        if (opts.autoCreateMaintenanceProjects()) {
            for (ContractMeta cm : contractMetaByLegacyId.values()) {
                if (!"maintenance".equals(cm.serviceType()) || maintenanceContractsWithProject.contains(cm.targetId())) {
                    continue;
                }
                String mapSourceKey = "contract:" + cm.legacyId();
                Long targetId = existingMap.get(mapKey("zj_contract_maintenance_auto_project", mapSourceKey));
                if (targetId != null && rowExists("erp_project", targetId)) {
                    maintenanceContractsWithProject.add(cm.targetId());
                    ProjectMeta pm = new ProjectMeta(targetId, cm.targetId(),
                        jdbc.queryForObject("SELECT project_no FROM erp_project WHERE id=?", String.class, targetId),
                        cm.title(), cm.startsOn(), cm.endsOn(), cm.ownerEmployeeId());
                    maintenanceProjects.put(targetId, pm);
                    maintenanceByNormName.putIfAbsent(normalizeTitle(cm.title()), pm);
                    stats.inc("erp_project_auto_wb", "reused");
                    continue;
                }
                String baseNo = cm.contractNo();
                String projNo = !usedProjectNos.contains(baseNo) ? baseNo
                    : projectAllocator.allocateNew("maintenance");
                String status = "completed".equals(cm.status()) ? "completed" : "in_progress";
                jdbc.update("""
                    INSERT INTO erp_project(
                      project_no, external_project_no, name, contract_id, customer_id, description,
                      manager_employee_id, planned_start, planned_end, progress, status,
                      service_type, auto_from_contract
                    ) VALUES(?,?,?, ?,NULL,'由旧版维保合同自动补齐维保项目',?,?,?,0,?,'maintenance',TRUE)
                    """, projNo, cm.externalContractNo(), truncate(cm.title(), 240), cm.targetId(), cm.ownerEmployeeId(),
                    toSqlDate(cm.startsOn()), toSqlDate(cm.endsOn()), status);
                targetId = lastId();
                usedProjectNos.add(projNo);
                jdbc.update("INSERT INTO erp_contract_project(contract_id, project_id, relation_type) VALUES(?,?,'service') ON CONFLICT DO NOTHING",
                    cm.targetId(), targetId);
                jdbc.update("INSERT INTO erp_maintenance_project(project_id, current_contract_id, updated_by) VALUES(?,?,?) ON CONFLICT (project_id) DO NOTHING",
                    targetId, cm.targetId(), actorId);
                recordMapping("zj_contract_maintenance_auto_project", mapSourceKey,
                    LegacySqlParser.sha256Hex(mapSourceKey.getBytes(StandardCharsets.UTF_8)),
                    decisionSha, "erp_project", targetId, archiveSha);
                stats.inc("erp_project_auto_wb", "inserted");

                ProjectMeta pm = new ProjectMeta(targetId, cm.targetId(), projNo, cm.title(), cm.startsOn(), cm.endsOn(), cm.ownerEmployeeId());
                maintenanceProjects.put(targetId, pm);
                maintenanceByNormName.putIfAbsent(normalizeTitle(cm.title()), pm);
                maintenanceContractsWithProject.add(cm.targetId());
            }
        }
        projectAllocator.flush();

        // 8. Sync Maintenance Cards (zj_wbcard + zj_wbcard_number + zj_project_material -> erp_maintenance_card & legacy numbers)
        Map<String, String> cardIdToLegacyProjectId = new LinkedHashMap<>();
        for (Map<String, String> pm : rows(dump, "zj_project_material")) {
            String cid = trimToNull(pm.get("card_id"));
            String pid = trimToNull(pm.get("project_id"));
            if (cid != null && pid != null) cardIdToLegacyProjectId.put(cid, pid);
        }

        long maxCardSeq = 0L;
        for (Map<String, String> n : rows(dump, "zj_wbcard_number")) {
            String code = trimToNull(n.get("code"));
            if (code != null) {
                registerLegacyCardNumber(code);
                maxCardSeq = Math.max(maxCardSeq, parseNumericCode(code));
            }
        }

        Set<String> existingCardCodes = new HashSet<>(jdbc.queryForList("SELECT code FROM erp_maintenance_card", String.class));
        for (Map<String, String> card : rows(dump, "zj_wbcard")) {
            String cardId = trimToNull(card.get("id"));
            String code = truncate(trimToNull(card.get("code")), 100);
            if (cardId == null || code == null) continue;
            registerLegacyCardNumber(code);
            maxCardSeq = Math.max(maxCardSeq, parseNumericCode(code));
            stats.inc("erp_maintenance_card_legacy_number", "registered");

            if (!opts.syncMaintenanceCards()) continue;

            // Locate linked maintenance project + contract
            ProjectMeta pm = null;
            String linkedLegacyProjId = cardIdToLegacyProjectId.get(cardId);
            if (linkedLegacyProjId != null && projectIdMap.containsKey(linkedLegacyProjId)) {
                pm = maintenanceProjects.get(projectIdMap.get(linkedLegacyProjId));
            }
            if (pm == null) {
                pm = maintenanceByNormName.get(normalizeTitle(card.get("title")));
            }
            if (pm == null || pm.contractId() == null) {
                stats.inc("erp_maintenance_card", "reserved_only");
                continue;
            }

            boolean printed = "Y".equalsIgnoreCase(trimToNull(card.get("print_check")));
            boolean sent = "Y".equalsIgnoreCase(trimToNull(card.get("send_check")));
            String publicStatus = sent ? "delivered" : (printed ? "preparing" : "not_started");
            jdbc.update("""
                UPDATE erp_maintenance_project
                SET public_card_status = CASE
                    WHEN public_card_status IN ('sent','delivered') THEN public_card_status
                    WHEN ? IN ('sent','delivered') THEN ?
                    WHEN public_card_status='not_started' THEN ?
                    ELSE public_card_status
                END
                WHERE project_id=?
                """, publicStatus, publicStatus, publicStatus, pm.projectId());

            if (existingCardCodes.contains(code)) {
                jdbc.update("UPDATE erp_maintenance_card SET printed=(printed OR ?), sent=(sent OR ?) WHERE code=?", printed, sent, code);
                stats.inc("erp_maintenance_card", "reused");
                continue;
            }

            LocalDate cardStart = pm.startsOn() != null ? pm.startsOn() : Optional.ofNullable(parseDate(card.get("create_time"))).orElse(today);
            LocalDate cardEnd = (pm.endsOn() != null && !pm.endsOn().isBefore(cardStart)) ? pm.endsOn() : cardStart.plusYears(1).minusDays(1);
            String leaderName = resolveCardLeader(pm, card, employeePhoneById);
            String phone = resolveCardPhone(pm, card, nameToPhone, employeePhoneById);

            byte[] pdfBytes = createLegacyCardPlaceholderPdf(code, printed, sent, card.get("create_time"));
            String pdfFilename = truncate(nonBlank(card.get("title"), "维保公示卡") + "_" + code + ".pdf", 240);
            PrivateFileStorage.StoredFile stored = storage.storeBytes(pdfBytes, pdfFilename, "application/pdf");
            createdStorageKeys.add(stored.key());

            jdbc.update("""
                INSERT INTO erp_file_object(storage_key, sha256, byte_size, media_type, original_name, uploaded_by)
                VALUES(?,?,?,?,?,?)
                """, stored.key(), stored.sha256(), stored.size(), "application/pdf", stored.originalName(), actorId);
            long fileId = lastId();

            jdbc.update("""
                INSERT INTO erp_maintenance_card(
                  project_id, contract_id, file_id, code, project_name, company,
                  leader, phone, systems, starts_on, ends_on, printed, sent, created_by
                ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, pm.projectId(), pm.contractId(), fileId, code,
                truncate(nonBlank(card.get("title"), pm.projectName()), 255),
                MaintenanceCardRenderer.FIXED_COMPANY,
                truncate(leaderName, 100),
                truncate(phone, 255),
                "由旧版维保公示卡迁入（原编号 " + code + "）",
                toSqlDate(cardStart), toSqlDate(cardEnd), printed, sent, actorId);
            long targetCardId = lastId();
            existingCardCodes.add(code);

            jdbc.update("INSERT INTO erp_contract_file(contract_id, file_id, file_type, title, created_by) VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING",
                pm.contractId(), fileId, "maintenance_card", "历史维保卡 " + code, actorId);
            recordMapping("zj_wbcard", cardId, rowSha(card), decisionSha, "erp_maintenance_card", targetCardId, archiveSha);
            stats.inc("erp_maintenance_card", "inserted");
        }

        // 9. Migrate Legacy Project Documents (zj_project_document -> erp_legacy_project_document)
        if (opts.syncLegacyDocuments()) {
            for (Map<String, String> doc : rows(dump, "zj_project_document")) {
                String docId = trimToNull(doc.get("id"));
                String legacyProjId = trimToNull(doc.get("project_id"));
                Long targetProjId = legacyProjId != null ? projectIdMap.get(legacyProjId) : null;
                if (docId == null || targetProjId == null) {
                    stats.inc("erp_legacy_project_document", "skipped");
                    continue;
                }
                String kind = "report".equalsIgnoreCase(trimToNull(doc.get("kind"))) ? "historical_report" : "project_document";
                String title = truncate(nonBlank(doc.get("name"), "历史文档-" + docId), 240);
                SnapshotMeta snap = parseSnapshotMeta(doc.get("legacy_snapshot"));
                Timestamp origCreated = parseTimestamp(doc.get("created_at"));
                StringBuilder note = new StringBuilder();
                if (trimToNull(doc.get("files")) != null) note.append("原文件：").append(doc.get("files").trim());
                if (snap.manager() != null) {
                    if (!note.isEmpty()) note.append("；");
                    note.append("报告负责人：").append(snap.manager());
                }

                Integer exists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM erp_legacy_project_document WHERE source_namespace=? AND source_table='zj_project_document' AND source_key=?",
                    Integer.class, SOURCE_NAMESPACE, docId);
                if (exists != null && exists > 0) {
                    stats.inc("erp_legacy_project_document", "reused");
                    continue;
                }
                jdbc.update("""
                    INSERT INTO erp_legacy_project_document(
                      project_id, title, document_kind, report_no, source_namespace, source_table, source_key,
                      original_created_at, original_status, archive_note
                    ) VALUES(?,?,?,?,?,?,?,?,?,?)
                    """, targetProjId, title, kind, truncate(snap.reportNo(), 100),
                    SOURCE_NAMESPACE, "zj_project_document", docId,
                    origCreated, truncate(snap.status(), 200), truncate(note.toString(), 2000));
                stats.inc("erp_legacy_project_document", "inserted");
            }
        }

        // 10. Sync Number Pools & Maintenance Card Sequence
        if (opts.syncNumberPools()) {
            for (Map<String, String> seqRow : rows(dump, "zj_wbcard_sequence")) {
                maxCardSeq = Math.max(maxCardSeq, parseNumericCode(seqRow.get("sequence_value")));
            }
            if (maxCardSeq > 0) {
                jdbc.update("UPDATE erp_maintenance_card_sequence SET last_number=GREATEST(last_number,?) WHERE id=1", maxCardSeq);
            }
            seedLegacySequenceRows(dump);
            // Ensure erp_number_pool high-water marks cover both new and legacy format numbers across contracts and projects
            jdbc.update("""
                INSERT INTO erp_number_pool(service_type, number_format, number_year, last_number)
                SELECT service_type,
                       'new' AS number_format,
                       (regexp_match(code, '^ZJ[A-Z]{2}-(20\\d{2})-(\\d{1,8})$'))[1]::INT AS y,
                       MAX((regexp_match(code, '^ZJ[A-Z]{2}-(20\\d{2})-(\\d{1,8})$'))[2]::INT) AS seq
                FROM (
                  SELECT service_type, contract_no AS code FROM erp_contract WHERE contract_no ~ '^ZJ[A-Z]{2}-20\\d{2}-\\d{1,8}$'
                  UNION ALL
                  SELECT service_type, project_no AS code FROM erp_project WHERE project_no ~ '^ZJ[A-Z]{2}-20\\d{2}-\\d{1,8}$'
                ) t
                GROUP BY service_type, y
                ON CONFLICT (service_type, number_format, number_year)
                DO UPDATE SET last_number=GREATEST(erp_number_pool.last_number, EXCLUDED.last_number), updated_at=CURRENT_TIMESTAMP(3)
                """);
            jdbc.update("""
                INSERT INTO erp_number_pool(service_type, number_format, number_year, last_number)
                SELECT service_type,
                       'legacy' AS number_format,
                       (regexp_match(code, '^ZJXF(20\\d{2})\\d{2}[A-Z]{2}(\\d{1,8})$'))[1]::INT AS y,
                       MAX((regexp_match(code, '^ZJXF(20\\d{2})\\d{2}[A-Z]{2}(\\d{1,8})$'))[2]::INT) AS seq
                FROM (
                  SELECT service_type, project_no AS code FROM erp_project WHERE project_no ~ '^ZJXF20\\d{4}[A-Z]{2}\\d{1,8}$'
                ) t
                GROUP BY service_type, y
                ON CONFLICT (service_type, number_format, number_year)
                DO UPDATE SET last_number=GREATEST(erp_number_pool.last_number, EXCLUDED.last_number), updated_at=CURRENT_TIMESTAMP(3)
                """);
            stats.inc("erp_number_pool", "synced");
        }

        // 11. Write audit batch run into erp_legacy_migration_run
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fileName", fileName);
        summary.put("sourceDatabase", dump.sourceDatabase());
        summary.put("durationMs", System.currentTimeMillis() - startedAt);
        summary.put("options", opts);
        summary.put("counts", stats.asMap());
        String summaryJson = writeJson(summary);

        jdbc.update("""
            INSERT INTO erp_legacy_migration_run(source_namespace, archive_sha256, decision_sha256, summary_json)
            VALUES(?,?,?,?)
            ON CONFLICT (source_namespace, archive_sha256, decision_sha256)
            DO UPDATE SET summary_json=EXCLUDED.summary_json
            """, SOURCE_NAMESPACE, archiveSha, decisionSha, summaryJson);
        Long runId = jdbc.queryForObject(
            "SELECT id FROM erp_legacy_migration_run WHERE source_namespace=? AND archive_sha256=? AND decision_sha256=?",
            Long.class, SOURCE_NAMESPACE, archiveSha, decisionSha);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", runId);
        result.put("archiveSha256", archiveSha);
        result.put("decisionSha256", decisionSha);
        result.put("durationMs", System.currentTimeMillis() - startedAt);
        result.put("counts", stats.asMap());
        result.put("summary", summary);
        return result;
    }

    private List<Map<String, Object>> buildTableInventory(LegacySqlParser.ParsedDump dump) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (var e : dump.tables().entrySet()) {
            String t = e.getKey();
            int n = e.getValue().size();
            if (n == 0 && !t.startsWith("zj") && !Set.of("sys_user", "sys_file").contains(t)) continue;
            String disposition = MAPPED_TABLES.contains(t) ? "mapped"
                : (REFERENCE_TABLES.contains(t) ? "reference" : "ignored");
            String target = switch (t) {
                case "zj_employee" -> "erp_employee";
                case "zj_intermediary" -> "erp_partner";
                case "zj_contract_maintenance", "zj_contract_inspection", "zj_contract_rating", "zj_contract_assessment", "zj_contract_other" -> "erp_contract / erp_contract_service / erp_contract_partner";
                case "zj_work_project" -> "erp_project / erp_contract_project / erp_maintenance_project";
                case "zj_wbcard", "zj_wbcard_number", "zj_project_material" -> "erp_maintenance_card / erp_maintenance_card_legacy_number";
                case "zj_project_document" -> "erp_legacy_project_document";
                case "zjerp_wbcard_phone" -> "erp_maintenance_contact / erp_employee.phone";
                case "zj_wbcard_sequence", "zj_work_project_sequence" -> "erp_maintenance_card_sequence / erp_number_pool";
                case "sys_user" -> "erp_identity / erp_identity_role（初始密码 123456）";
                default -> "安全跳过（系统日志 / 历史快照 / 不再使用的表）";
            };
            list.add(Map.of("table", t, "rows", n, "disposition", disposition, "target", target));
        }
        list.sort(Comparator.comparing((Map<String, Object> m) -> switch ((String) m.get("disposition")) {
            case "mapped" -> 0;
            case "reference" -> 1;
            default -> 2;
        }).thenComparing(m -> (String) m.get("table")));
        return list;
    }

    private List<Map<String, Object>> collectWarnings(
        LegacySqlParser.ParsedDump dump,
        Map<String, Map<String, String>> contracts,
        List<Map<String, String>> projects,
        List<Map<String, String>> employees,
        List<Map<String, String>> cards
    ) {
        List<Map<String, Object>> warnings = new ArrayList<>();
        int nonConformingContracts = 0;
        Map<String, Integer> contractNoDup = new LinkedHashMap<>();
        int badDateRangeContracts = 0;
        for (var e : contracts.entrySet()) {
            String table = e.getKey().split(":", 2)[0];
            String svc = CONTRACT_TABLE_SERVICE_TYPE.get(table);
            Map<String, String> r = e.getValue();
            String no = cleanLegacyNo(r.get("contract_id"));
            if (!isConformingContractNo(no, svc)) nonConformingContracts++;
            if (no != null) contractNoDup.merge(no, 1, Integer::sum);
            LocalDate s = parseDate(r.get("start_time")), end = parseDate(r.get("end_time"));
            if (s != null && end != null && end.isBefore(s)) badDateRangeContracts++;
        }
        long dupContractNoCount = contractNoDup.values().stream().filter(v -> v > 1).count();
        if (nonConformingContracts > 0) {
            warnings.add(Map.of("level", "info", "title", "非标准/空白合同编号转入「其他编号」并由编号池重新分配",
                "count", nonConformingContracts,
                "detail", "共有 " + nonConformingContracts + " 份合同的原编号为空或不符合当前业务前缀规则，有原编号的将保留至「其他编号」，系统编号统一从新版编号池顺序分配。"));
        }
        int nonConformingProjects = 0;
        for (Map<String, String> p : projects) {
            String svc = LEGACY_CODE_TO_SERVICE.getOrDefault(trimToNull(p.get("project_type")), "other");
            String no = cleanLegacyNo(p.get("project_no"));
            if (!isConformingProjectNo(no, svc)) nonConformingProjects++;
        }
        if (nonConformingProjects > 0) {
            warnings.add(Map.of("level", "info", "title", "非标准项目编号转入「其他编号」并从编号池分配",
                "count", nonConformingProjects,
                "detail", "共有 " + nonConformingProjects + " 个项目编号不属于 ZJXFYYYYMM类型NNN 或 ZJ类型-YYYY-NNN 规则（如 LEGACY-REPORT-*），原编号将存入「其他编号」，系统编号由编号池分配。"));
        }
        if (dupContractNoCount > 0) {
            warnings.add(Map.of("level", "warn", "title", "重复合同编号自动去重",
                "count", dupContractNoCount,
                "detail", "检测到 " + dupContractNoCount + " 组重复合同编号，第二条起将自动追加原记录 ID 后缀并将原编号保留在外部合同编号字段。"));
        }
        if (badDateRangeContracts > 0) {
            warnings.add(Map.of("level", "warn", "title", "合同结束日期早于开始日期",
                "count", badDateRangeContracts,
                "detail", "发现 " + badDateRangeContracts + " 份旧版合同结束日期早于开始日期，将原样迁入以便人工核对修正。"));
        }
        long pendingEmployees = employees.stream().filter(e -> "待确认".equals(trimToNull(e.get("employee_type")))).count();
        if (pendingEmployees > 0) {
            warnings.add(Map.of("level", "info", "title", "待确认员工类型自动重映射",
                "count", pendingEmployees,
                "detail", "其中担任过项目负责人/技术负责人的自动映射为工程师（engineer），其余映射为操作员（operator），可在员工档案调整。"));
        }
        long missingClientProjects = projects.stream().filter(p -> trimToNull(p.get("client_name")) == null).count();
        if (missingClientProjects > 0) {
            warnings.add(Map.of("level", "info", "title", "历史项目未单独录入甲方名称",
                "count", missingClientProjects,
                "detail", "这些项目将保留客户为空（显示“暂未指定”），避免根据项目标题虚构甲方档案。"));
        }
        long eligibleUsers = countEligibleUsers(dump);
        long sysUsers = rows(dump, "sys_user").size();
        if (sysUsers > 0) {
            warnings.add(Map.of("level", "info", "title", "旧系统员工账号同步迁入（初始密码 123456）",
                "count", eligibleUsers,
                "detail", "共有 " + eligibleUsers + " 个有效在用员工账号（保留现有 admin 超级账户并跳过已删除账号如 ry），迁入后统一使用初始密码 123456 登录。"));
        }
        if (!cards.isEmpty()) {
            warnings.add(Map.of("level", "info", "title", "历史维保卡状态与卡号池同步",
                "count", cards.size(),
                "detail", "所有历史维保卡编号将写入防重号池，已匹配到维保项目的卡片会同步打印/邮寄状态并生成归档占位 PDF。"));
        }
        return warnings;
    }

    private List<Map<String, Object>> buildMappingPlan(
        int eligibleUsers,
        List<Map<String, String>> employees,
        List<Map<String, String>> partners,
        Set<String> distinctCustomers,
        Map<String, Map<String, String>> contracts,
        List<Map<String, String>> projects,
        int autoMaintenanceCount,
        List<Map<String, String>> cards,
        int matchedCards,
        List<Map<String, String>> docs,
        List<Map<String, String>> phones,
        Set<String> existingMappedKeys,
        MigrationOptions opts
    ) {
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(planRow("系统登录账号", "sys_user", "erp_identity", eligibleUsers, "跳过已删除及 admin 超级账户；初始密码统一为 123456", opts.migrateUsers()));
        items.add(planRow("员工档案", "zj_employee", "erp_employee", employees.size(), "同步岗位类型与手机号", true));
        items.add(planRow("中间人/合作方", "zj_intermediary", "erp_partner", partners.size(), "保留联系方式并关联合作合同", true));
        items.add(planRow("甲方单位", "zj_work_project.client_name", "erp_customer", distinctCustomers.size(), "按甲方名称去重提取", true));
        items.add(planRow("合同档案", "zj_contract_*", "erp_contract", contracts.size(), "含维保/检测/评定/评估/其他共5张分表", true));
        items.add(planRow("工作项目", "zj_work_project", "erp_project", projects.size(), "自动关联合同与双负责人", true));
        items.add(planRow("未关联项目的维保合同补齐", "zj_contract_maintenance", "erp_project + erp_maintenance_project",
            autoMaintenanceCount, "为尚无对应工作项目的维保合同生成维保项目", opts.autoCreateMaintenanceProjects()));
        items.add(planRow("历史维保公示卡", "zj_wbcard", "erp_maintenance_card",
            matchedCards, "总计 " + cards.size() + " 张卡（全部卡号均写入防重号表）", opts.syncMaintenanceCards()));
        items.add(planRow("历史项目文档/报告", "zj_project_document", "erp_legacy_project_document",
            docs.size(), "保留原报告编号、状态及文件路径记录", opts.syncLegacyDocuments()));
        items.add(planRow("维保常用电话", "zjerp_wbcard_phone", "erp_maintenance_contact", phones.size(), "并同步补齐同名员工手机号", true));
        return items;
    }

    private Map<String, Object> planRow(String label, String source, String target, int count, String note, boolean enabled) {
        return Map.of("label", label, "source", source, "target", target, "count", count, "note", note, "enabled", enabled);
    }

    private Map<String, Object> buildSamples(
        LegacySqlParser.ParsedDump dump,
        Map<String, Map<String, String>> contracts,
        List<Map<String, String>> projects,
        List<Map<String, String>> employees,
        List<Map<String, String>> cards,
        LocalDate today
    ) {
        List<Map<String, Object>> contractSamples = new ArrayList<>();
        Set<String> seenContractNos = new HashSet<>();
        Map<String, Integer> simContractSeq = new HashMap<>();
        for (var e : contracts.entrySet()) {
            if (contractSamples.size() >= 6) break;
            String[] parts = e.getKey().split(":", 2);
            String svc = CONTRACT_TABLE_SERVICE_TYPE.get(parts[0]);
            Map<String, String> r = e.getValue();
            String rawNo = cleanLegacyNo(r.get("contract_id"));
            String previewNo;
            String previewExt = null;
            if (isConformingContractNo(rawNo, svc) && !seenContractNos.contains(rawNo)) {
                previewNo = rawNo;
            } else {
                previewExt = truncate(rawNo, 160);
                int seq = simContractSeq.merge(svc, 1, Integer::sum);
                previewNo = String.format(Locale.ROOT, "%s-%d-%03d", BusinessNumberPool.newPrefix(svc), today.getYear(), seq);
            }
            seenContractNos.add(previewNo);
            LocalDate end = parseDate(r.get("end_time"));
            contractSamples.add(Map.of(
                "legacySource", parts[0] + " #" + r.get("id"),
                "legacyContractId", nonBlank(r.get("contract_id"), "—"),
                "mappedContractNo", previewNo,
                "externalContractNo", nonBlank(previewExt, "—"),
                "title", nonBlank(r.get("contract_name"), "—"),
                "serviceType", svc,
                "status", (end != null && end.isBefore(today)) ? "completed" : "active"
            ));
        }

        List<Map<String, Object>> projectSamples = new ArrayList<>();
        Set<String> seenProjectNos = new HashSet<>();
        Map<String, Integer> simProjectSeq = new HashMap<>();
        for (int i = 0; i < Math.min(6, projects.size()); i++) {
            Map<String, String> p = projects.get(i);
            String pt = trimToNull(p.get("project_type"));
            String svc = LEGACY_CODE_TO_SERVICE.getOrDefault(pt, "other");
            String rawNo = cleanLegacyNo(p.get("project_no"));
            String previewNo;
            String previewExt = null;
            if (isConformingProjectNo(rawNo, svc) && !seenProjectNos.contains(rawNo)) {
                previewNo = rawNo;
            } else {
                previewExt = truncate(rawNo, 160);
                int seq = simProjectSeq.merge(svc, 1, Integer::sum);
                previewNo = String.format(Locale.ROOT, "%s-%d-%03d", BusinessNumberPool.newPrefix(svc), today.getYear(), seq);
            }
            seenProjectNos.add(previewNo);
            projectSamples.add(Map.of(
                "legacyId", nonBlank(p.get("id"), ""),
                "legacyType", nonBlank(pt, "QT"),
                "projectNo", previewNo,
                "externalProjectNo", nonBlank(previewExt, "—"),
                "name", nonBlank(p.get("project_name"), "—"),
                "mappedServiceType", svc
            ));
        }
        return Map.of("contracts", contractSamples, "projects", projectSamples);
    }

    private Map<String, Map<String, String>> collectAllContracts(LegacySqlParser.ParsedDump dump) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (String table : CONTRACT_TABLE_SERVICE_TYPE.keySet()) {
            for (Map<String, String> r : rows(dump, table)) {
                String id = trimToNull(r.get("id"));
                if (id != null) out.put(table + ":" + id, r);
            }
        }
        return out;
    }

    private int countMaintenanceContractsWithWorkProject(Map<String, Map<String, String>> contracts, List<Map<String, String>> projects) {
        Set<String> wbIds = new HashSet<>();
        for (var e : contracts.entrySet()) {
            if (e.getKey().startsWith("zj_contract_maintenance:")) {
                wbIds.add(trimToNull(e.getValue().get("id")));
            }
        }
        Set<String> linked = new HashSet<>();
        for (Map<String, String> p : projects) {
            String cid = trimToNull(p.get("contract_id"));
            if ("WB".equals(trimToNull(p.get("project_type"))) && cid != null && wbIds.contains(cid)) {
                linked.add(cid);
            }
        }
        return linked.size();
    }

    private int countCardMatches(
        LegacySqlParser.ParsedDump dump,
        Map<String, Map<String, String>> contracts,
        List<Map<String, String>> projects
    ) {
        Set<String> normTitles = new HashSet<>();
        for (var e : contracts.entrySet()) {
            if (e.getKey().startsWith("zj_contract_maintenance:")) {
                normTitles.add(normalizeTitle(e.getValue().get("contract_name")));
            }
        }
        for (Map<String, String> p : projects) {
            if ("WB".equals(trimToNull(p.get("project_type")))) {
                normTitles.add(normalizeTitle(p.get("project_name")));
            }
        }
        Set<String> materialCards = new HashSet<>();
        for (Map<String, String> pm : rows(dump, "zj_project_material")) {
            String cid = trimToNull(pm.get("card_id"));
            if (cid != null) materialCards.add(cid);
        }
        int matched = 0;
        for (Map<String, String> card : rows(dump, "zj_wbcard")) {
            if (materialCards.contains(trimToNull(card.get("id"))) || normTitles.contains(normalizeTitle(card.get("title")))) {
                matched++;
            }
        }
        return matched;
    }

    private String resolveCardLeader(ProjectMeta pm, Map<String, String> card, Map<Long, String> employeePhoneById) {
        if (pm.managerEmployeeId() != null) {
            String name = jdbc.queryForList("SELECT full_name FROM erp_employee WHERE id=?", String.class, pm.managerEmployeeId())
                .stream().findFirst().orElse(null);
            if (name != null && !name.isBlank()) return name;
        }
        String upd = trimToNull(card.get("update_by"));
        return upd != null ? upd : "";
    }

    private String resolveCardPhone(
        ProjectMeta pm,
        Map<String, String> card,
        Map<String, String> nameToPhone,
        Map<Long, String> employeePhoneById
    ) {
        if (pm.managerEmployeeId() != null && employeePhoneById.containsKey(pm.managerEmployeeId())) {
            return employeePhoneById.get(pm.managerEmployeeId());
        }
        String upd = trimToNull(card.get("update_by"));
        if (upd != null && nameToPhone.containsKey(upd)) {
            return nameToPhone.get(upd);
        }
        return "0371-53392119";
    }

    private byte[] createLegacyCardPlaceholderPdf(String code, boolean printed, boolean sent, String createdAt) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 14);
                cs.newLineAtOffset(56, 760);
                cs.showText("ZJERP Legacy Maintenance Card Archive");
                cs.endText();

                String[] lines = {
                    "Card Code: " + code,
                    "Printed: " + (printed ? "YES" : "NO") + "    Sent: " + (sent ? "YES" : "NO"),
                    "Legacy Created At: " + nonBlank(createdAt, "-"),
                    "Note: Placeholder PDF generated during SQL dump migration."
                };
                float y = 720;
                for (String line : lines) {
                    cs.beginText();
                    cs.setFont(font, 11);
                    cs.newLineAtOffset(56, y);
                    cs.showText(line);
                    cs.endText();
                    y -= 22;
                }
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("生成历史维保卡占位 PDF 失败", e);
        }
    }

    private void registerLegacyCardNumber(String code) {
        jdbc.update("""
            INSERT INTO erp_maintenance_card_legacy_number(code, source_namespace)
            VALUES(?,?)
            ON CONFLICT (code) DO NOTHING
            """, truncate(code, 100), SOURCE_NAMESPACE);
    }

    private long parseNumericCode(String s) {
        if (s == null) return 0L;
        String t = s.trim();
        if (!t.matches("\\d{1,15}")) return 0L;
        try { return Long.parseLong(t); } catch (NumberFormatException e) { return 0L; }
    }

    private Integer parsePositiveInt(String s) {
        if (s == null) return null;
        try {
            int v = Integer.parseInt(s.trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private int countEligibleUsers(LegacySqlParser.ParsedDump dump) {
        int count = 0;
        for (Map<String, String> u : rows(dump, "sys_user")) {
            String uname = trimToNull(u.get("user_name"));
            if (uname == null || "admin".equalsIgnoreCase(uname)) continue;
            if (!"0".equals(nonBlank(u.get("del_flag"), "0"))) continue;
            count++;
        }
        return count;
    }

    private void migrateLegacyUsers(
        LegacySqlParser.ParsedDump dump,
        Map<String, Long> existingMap,
        Stats stats,
        String decisionSha,
        String archiveSha
    ) {
        List<Map<String, String>> users = rows(dump, "sys_user");
        if (users.isEmpty()) return;

        Map<String, String> legacyRoleKeyById = new LinkedHashMap<>();
        for (Map<String, String> r : rows(dump, "sys_role")) {
            String rid = trimToNull(r.get("role_id"));
            String rkey = trimToNull(r.get("role_key"));
            if (rid != null && rkey != null) legacyRoleKeyById.put(rid, rkey.toLowerCase(Locale.ROOT));
        }
        Map<String, Set<String>> userRoleKeys = new LinkedHashMap<>();
        for (Map<String, String> ur : rows(dump, "sys_user_role")) {
            String uid = trimToNull(ur.get("user_id"));
            String rid = trimToNull(ur.get("role_id"));
            String rkey = rid == null ? null : legacyRoleKeyById.get(rid);
            if (uid != null && rkey != null) {
                userRoleKeys.computeIfAbsent(uid, k -> new HashSet<>()).add(rkey);
            }
        }

        Long managerRoleId = jdbc.queryForObject("SELECT id FROM erp_role WHERE code='manager'", Long.class);
        Long employeeRoleId = jdbc.queryForObject("SELECT id FROM erp_role WHERE code='employee'", Long.class);
        Map<String, Long> existingByLowerUsername = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT id, lower(username) AS uname FROM erp_identity")) {
            existingByLowerUsername.put(Objects.toString(r.get("uname"), ""), ((Number) r.get("id")).longValue());
        }

        String defaultHash = null;
        for (Map<String, String> u : users) {
            String legacyUid = trimToNull(u.get("user_id"));
            String username = truncate(trimToNull(u.get("user_name")), 100);
            if (legacyUid == null || username == null) continue;
            if ("admin".equalsIgnoreCase(username)) {
                stats.inc("erp_identity", "skipped_admin");
                continue;
            }
            if (!"0".equals(nonBlank(u.get("del_flag"), "0"))) {
                stats.inc("erp_identity", "skipped_deleted");
                continue;
            }

            String displayName = truncate(nonBlank(u.get("nick_name"), username), 200);
            String status = "0".equals(nonBlank(u.get("status"), "0")) ? "active" : "disabled";
            Set<String> rkeys = userRoleKeys.getOrDefault(legacyUid, Set.of());
            boolean isManager = rkeys.contains("manager") || rkeys.contains("admin");
            Long roleId = isManager ? managerRoleId : employeeRoleId;

            Long targetId = existingMap.get(mapKey("sys_user", legacyUid));
            if (targetId != null && rowExists("erp_identity", targetId)) {
                jdbc.update("UPDATE erp_identity SET display_name=?, status=? WHERE id=?", displayName, status, targetId);
                stats.inc("erp_identity", "reused");
                continue;
            }

            Long matchedId = existingByLowerUsername.get(username.toLowerCase(Locale.ROOT));
            if (matchedId != null) {
                recordMapping("sys_user", legacyUid, rowSha(u), decisionSha, "erp_identity", matchedId, archiveSha);
                stats.inc("erp_identity", "matched");
                continue;
            }

            if (defaultHash == null) {
                defaultHash = passwordEncoder.encode("123456");
            }
            jdbc.update("""
                INSERT INTO erp_identity(username, password_hash, display_name, status)
                VALUES(?,?,?,?)
                """, username, defaultHash, displayName, status);
            targetId = lastId();
            if (roleId != null) {
                jdbc.update("INSERT INTO erp_identity_role(identity_id, role_id) VALUES(?,?) ON CONFLICT (identity_id) DO NOTHING",
                    targetId, roleId);
            }
            existingByLowerUsername.put(username.toLowerCase(Locale.ROOT), targetId);
            recordMapping("sys_user", legacyUid, rowSha(u), decisionSha, "erp_identity", targetId, archiveSha);
            stats.inc("erp_identity", "inserted");
        }
    }

    private boolean isConformingContractNo(String rawNo, String serviceType) {
        if (rawNo == null) return false;
        String prefix = BusinessNumberPool.newPrefix(serviceType);
        return rawNo.matches("^" + Pattern.quote(prefix) + "-(20\\d{2})-(\\d{1,8})$");
    }

    private boolean isConformingProjectNo(String rawNo, String serviceType) {
        if (rawNo == null) return false;
        if (isConformingContractNo(rawNo, serviceType)) return true;
        String shortType = BusinessNumberPool.legacyShortCode(serviceType);
        return rawNo.matches("^ZJXF(20\\d{2})(\\d{2})" + Pattern.quote(shortType) + "(\\d{1,8})$");
    }

    private void seedLegacySequenceRows(LegacySqlParser.ParsedDump dump) {
        for (Map<String, String> seqRow : rows(dump, "zj_work_project_sequence")) {
            Integer year = parsePositiveInt(seqRow.get("number_year"));
            String pt = trimToNull(seqRow.get("project_type"));
            Integer val = parsePositiveInt(seqRow.get("sequence_value"));
            String svc = pt != null ? LEGACY_CODE_TO_SERVICE.get(pt) : null;
            if (year != null && year >= 2000 && svc != null && val != null) {
                jdbc.update("""
                    INSERT INTO erp_number_pool(service_type, number_format, number_year, last_number)
                    VALUES(?,'legacy',?,?)
                    ON CONFLICT (service_type, number_format, number_year)
                    DO UPDATE SET last_number=GREATEST(erp_number_pool.last_number, EXCLUDED.last_number), updated_at=CURRENT_TIMESTAMP(3)
                    """, svc, year, val);
            }
        }
    }

    private void seedPoolFromConformingNumber(String code, String serviceType) {
        if (code == null) return;
        Matcher mNew = Pattern.compile("^" + Pattern.quote(BusinessNumberPool.newPrefix(serviceType)) + "-(20\\d{2})-(\\d{1,8})$").matcher(code);
        if (mNew.matches()) {
            int year = Integer.parseInt(mNew.group(1));
            int seq = Integer.parseInt(mNew.group(2));
            if (year >= 2000 && seq > 0) {
                jdbc.update("""
                    INSERT INTO erp_number_pool(service_type, number_format, number_year, last_number)
                    VALUES(?,'new',?,?)
                    ON CONFLICT (service_type, number_format, number_year)
                    DO UPDATE SET last_number=GREATEST(erp_number_pool.last_number, EXCLUDED.last_number), updated_at=CURRENT_TIMESTAMP(3)
                    """, serviceType, year, seq);
            }
            return;
        }
        Matcher mLegacy = Pattern.compile("^ZJXF(20\\d{2})(\\d{2})" + Pattern.quote(BusinessNumberPool.legacyShortCode(serviceType)) + "(\\d{1,8})$").matcher(code);
        if (mLegacy.matches()) {
            int year = Integer.parseInt(mLegacy.group(1));
            int seq = Integer.parseInt(mLegacy.group(3));
            if (year >= 2000 && seq > 0) {
                jdbc.update("""
                    INSERT INTO erp_number_pool(service_type, number_format, number_year, last_number)
                    VALUES(?,'legacy',?,?)
                    ON CONFLICT (service_type, number_format, number_year)
                    DO UPDATE SET last_number=GREATEST(erp_number_pool.last_number, EXCLUDED.last_number), updated_at=CURRENT_TIMESTAMP(3)
                    """, serviceType, year, seq);
            }
        }
    }

    private String cleanLegacyNo(String raw) {
        String s = trimToNull(raw);
        if (s == null || "/".equals(s) || "null".equalsIgnoreCase(s) || "无".equals(s)) {
            return null;
        }
        return s;
    }

    private String computeProjectStatus(LocalDate start, LocalDate end) {
        LocalDate today = LocalDate.now(SHANGHAI);
        if (start != null && end != null && end.isBefore(today)) return "completed";
        if (start != null) return "in_progress";
        return "planned";
    }

    private String buildProjectDescription(Map<String, String> p) {
        List<String> parts = new ArrayList<>();
        if (trimToNull(p.get("site_address")) != null) parts.add("项目地址：" + p.get("site_address").trim());
        if (trimToNull(p.get("contact_name")) != null || trimToNull(p.get("contact_phone")) != null) {
            parts.add("现场联系人：" + nonBlank(p.get("contact_name"), "—") + " " + nonBlank(p.get("contact_phone"), ""));
        }
        if (trimToNull(p.get("remark")) != null) parts.add("备注：" + p.get("remark").trim());
        parts.add("由旧版 SQL 迁移（zj_work_project #" + nonBlank(p.get("id"), "") + "）");
        return String.join("\n", parts);
    }

    private String buildPartnerContact(Map<String, String> p) {
        List<String> parts = new ArrayList<>();
        if (trimToNull(p.get("phone")) != null) parts.add(p.get("phone").trim());
        if (trimToNull(p.get("company")) != null) parts.add(p.get("company").trim());
        if (trimToNull(p.get("email")) != null) parts.add(p.get("email").trim());
        return parts.isEmpty() ? null : truncate(String.join(" / ", parts), 240);
    }

    private Long mapEmployeeId(String legacyEmpId, Map<String, Long> employeeIdMap) {
        String k = trimToNull(legacyEmpId);
        return k == null ? null : employeeIdMap.get(k);
    }

    private String normalizeTitle(String s) {
        if (s == null) return "";
        String t = s.trim().replace(" ", "").replace("　", "");
        for (String suf : List.of("消防设施维护保养服务", "消防设施维护保养", "消防维护保养项目", "消防维护保养", "维护保养项目", "维护保养", "消防维保项目", "消防维保", "维保")) {
            if (t.endsWith(suf) && t.length() > suf.length() + 1) {
                t = t.substring(0, t.length() - suf.length());
            }
        }
        return t;
    }

    private LocalDate parseDate(String raw) {
        String s = trimToNull(raw);
        if (s == null || s.length() < 10) return null;
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private Timestamp parseTimestamp(String raw) {
        String s = trimToNull(raw);
        if (s == null) return null;
        try {
            if (s.length() >= 19) return Timestamp.valueOf(LocalDateTime.parse(s.substring(0, 19), TS_FMT));
            if (s.length() >= 10) return Timestamp.valueOf(LocalDate.parse(s.substring(0, 10)).atStartOfDay());
        } catch (Exception ignored) {}
        return null;
    }

    private Date toSqlDate(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }

    private BigDecimal parseAmount(String raw) {
        String s = trimToNull(raw);
        if (s == null) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        try {
            BigDecimal bd = new BigDecimal(s).setScale(2, RoundingMode.HALF_UP);
            return bd.signum() < 0 ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : bd;
        } catch (Exception e) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
    }

    private SnapshotMeta parseSnapshotMeta(String rawJson) {
        String s = trimToNull(rawJson);
        if (s == null) return new SnapshotMeta(null, null, null);
        try {
            JsonNode n = JSON.readTree(s);
            String rno = n.hasNonNull("report_id") ? trimToNull(n.get("report_id").asText()) : null;
            String isFinal = n.hasNonNull("report_isfinal") ? trimToNull(n.get("report_isfinal").asText()) : null;
            String mgr = n.hasNonNull("report_manager") ? trimToNull(n.get("report_manager").asText()) : null;
            String status = isFinal == null ? null : ("Y".equalsIgnoreCase(isFinal) ? "已定稿" : "草稿/未定稿");
            return new SnapshotMeta(rno, status, mgr);
        } catch (Exception e) {
            return new SnapshotMeta(null, null, null);
        }
    }

    private List<Map<String, String>> rows(LegacySqlParser.ParsedDump dump, String table) {
        return dump.tables().getOrDefault(table, List.of());
    }

    private Set<String> loadExistingMappedKeys() {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT source_table, source_key FROM erp_legacy_migration_map WHERE source_namespace=?", SOURCE_NAMESPACE);
        Set<String> set = new HashSet<>(rows.size() * 2);
        for (Map<String, Object> r : rows) {
            set.add(mapKey(Objects.toString(r.get("source_table"), ""), Objects.toString(r.get("source_key"), "")));
        }
        return set;
    }

    private Map<String, Long> loadExistingMapTargets() {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT source_table, source_key, target_id FROM erp_legacy_migration_map WHERE source_namespace=?", SOURCE_NAMESPACE);
        Map<String, Long> map = new LinkedHashMap<>(rows.size() * 2);
        for (Map<String, Object> r : rows) {
            if (r.get("target_id") instanceof Number n) {
                map.put(mapKey(Objects.toString(r.get("source_table"), ""), Objects.toString(r.get("source_key"), "")), n.longValue());
            }
        }
        return map;
    }

    private Map<String, Long> loadExistingNameMap(String sql, String col) {
        Map<String, Long> map = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(sql)) {
            String name = trimToNull(Objects.toString(r.get(col), null));
            if (name != null && r.get("id") instanceof Number n) {
                map.putIfAbsent(name, n.longValue());
            }
        }
        return map;
    }

    private boolean rowExists(String table, Long id) {
        if (id == null) return false;
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=?", Integer.class, id);
        return n != null && n > 0;
    }

    private long lastId() {
        Long id = jdbc.queryForObject("SELECT lastval()", Long.class);
        if (id == null) throw new IllegalStateException("获取自增主键失败");
        return id;
    }

    private void recordMapping(String sourceTable, String sourceKey, String rowSha, String decisionSha, String targetTable, long targetId, String archiveSha) {
        jdbc.update("""
            INSERT INTO erp_legacy_migration_map(
              source_namespace, source_table, source_key, source_sha256, decision_sha256, target_table, target_id, archive_sha256
            ) VALUES(?,?,?,?,?,?,?,?)
            ON CONFLICT (source_namespace, source_table, source_key)
            DO UPDATE SET source_sha256=EXCLUDED.source_sha256, decision_sha256=EXCLUDED.decision_sha256,
                          target_table=EXCLUDED.target_table, target_id=EXCLUDED.target_id, archive_sha256=EXCLUDED.archive_sha256
            """, SOURCE_NAMESPACE, sourceTable, sourceKey, rowSha, decisionSha, targetTable, targetId, archiveSha);
    }

    private String rowSha(Map<String, String> row) {
        return LegacySqlParser.sha256Hex(writeJson(row).getBytes(StandardCharsets.UTF_8));
    }

    private String writeJson(Object o) {
        try { return JSON.writeValueAsString(o); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String mapKey(String table, String key) { return table + "::" + key; }
    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
    private static String nonBlank(String s, String fallback) {
        String t = trimToNull(s);
        return t != null ? t : fallback;
    }
    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private record ContractMeta(Long targetId, String legacyId, String serviceType, String contractNo, String externalContractNo, String title, LocalDate startsOn, LocalDate endsOn, String status, Long ownerEmployeeId, String managerName) {}
    private record ProjectMeta(Long projectId, Long contractId, String projectNo, String projectName, LocalDate startsOn, LocalDate endsOn, Long managerEmployeeId) {}
    private record SnapshotMeta(String reportNo, String status, String manager) {}

    private static final class Stats {
        private final Map<String, Map<String, Integer>> map = new LinkedHashMap<>();
        void inc(String entity, String action) {
            map.computeIfAbsent(entity, k -> new LinkedHashMap<>()).merge(action, 1, Integer::sum);
        }
        Map<String, Map<String, Integer>> asMap() { return map; }
    }
}
