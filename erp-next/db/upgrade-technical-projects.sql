-- Run after upgrade-project-delivery.sql. Only seed existing data on first installation.
BEGIN;
ALTER TABLE erp_project ADD COLUMN IF NOT EXISTS area_sqm NUMERIC(14,2) CHECK (area_sqm >= 0);
DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_attribute WHERE attrelid='erp_project'::regclass
                 AND attname='partner_id' AND NOT attisdropped) THEN
    ALTER TABLE erp_project ADD COLUMN partner_id BIGINT REFERENCES erp_partner(id);
    UPDATE erp_project p SET partner_id=cp.partner_id
    FROM (SELECT contract_id,min(partner_id) partner_id FROM erp_contract_partner
          GROUP BY contract_id HAVING count(*)=1) cp
    WHERE p.contract_id=cp.contract_id AND p.service_type<>'maintenance';
    UPDATE erp_project p SET status='completed',progress=100
    WHERE p.service_type<>'maintenance' AND p.status IN ('planned','in_progress')
      AND EXISTS(SELECT FROM erp_project_delivery d WHERE d.project_id=p.id);
  END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_project_partner ON erp_project(partner_id) WHERE partner_id IS NOT NULL;
COMMIT;
