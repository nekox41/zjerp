package top.aameow.erpnext.equipment;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Ensures equipment management tables and indexes exist on startup for both
 * fresh and pre-existing erp_next databases.
 */
@Component
@Order(20)
public class EquipmentSchemaInitializer implements ApplicationRunner {
    private final JdbcTemplate jdbc;

    public EquipmentSchemaInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS equipment (
              id BIGSERIAL PRIMARY KEY,
              equipment_code VARCHAR(32) NOT NULL UNIQUE,
              qr_token VARCHAR(16) NOT NULL UNIQUE,
              equipment_type VARCHAR(64) NOT NULL,
              status VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE',
              current_holder_name VARCHAR(64),
              borrowed_at TIMESTAMPTZ,
              photo_path VARCHAR(255),
              remark VARCHAR(255),
              created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
              updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
              CONSTRAINT ck_equipment_status CHECK (status IN ('AVAILABLE', 'IN_USE'))
            )
            """);

        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS equipment_borrow_log (
              id BIGSERIAL PRIMARY KEY,
              equipment_id BIGINT NOT NULL REFERENCES equipment(id) ON DELETE CASCADE,
              action VARCHAR(16) NOT NULL,
              holder_name VARCHAR(64) NOT NULL,
              operator_name VARCHAR(64),
              note VARCHAR(255),
              operated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
              CONSTRAINT ck_equipment_borrow_log_action CHECK (action IN ('BORROW', 'RETURN'))
            )
            """);

        jdbc.execute("""
            CREATE INDEX IF NOT EXISTS idx_equipment_borrow_log_eq_time
              ON equipment_borrow_log (equipment_id, operated_at DESC)
            """);
    }
}
