-- Additive: each existing project keeps its row, legacy primary type and number.
-- Run once before deploying the API; rerunning never combines or renumbers projects.
BEGIN;
SET LOCAL lock_timeout = '5s';
CREATE TABLE IF NOT EXISTS erp_project_service_number (
  project_id BIGINT NOT NULL REFERENCES erp_project(id) ON DELETE CASCADE,
  service_type VARCHAR(40) NOT NULL CHECK(service_type IN
    ('maintenance','fire_inspection','fire_assessment','fire_evaluation','other')),
  project_no VARCHAR(80) NOT NULL UNIQUE,
  PRIMARY KEY(project_id,service_type)
);
-- Serialize the bootstrap with new single-service writers (including the legacy importer).
LOCK TABLE erp_project IN SHARE ROW EXCLUSIVE MODE;
CREATE OR REPLACE FUNCTION erp_sync_primary_service_number() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP='UPDATE' THEN
    UPDATE erp_project_service_number SET service_type=NEW.service_type,project_no=NEW.project_no
      WHERE project_id=NEW.id AND service_type=OLD.service_type;
  ELSE
    INSERT INTO erp_project_service_number(project_id,service_type,project_no)
    VALUES(NEW.id,NEW.service_type,NEW.project_no);
  END IF;
  RETURN NEW;
END;
$$;
CREATE OR REPLACE TRIGGER trg_project_primary_service_number
  AFTER INSERT OR UPDATE OF service_type,project_no ON erp_project
  FOR EACH ROW EXECUTE FUNCTION erp_sync_primary_service_number();
INSERT INTO erp_project_service_number(project_id,service_type,project_no)
SELECT id,service_type,project_no FROM erp_project
ON CONFLICT (project_id,service_type) DO NOTHING;
ALTER TABLE erp_project_delivery ADD COLUMN IF NOT EXISTS service_type VARCHAR(40);
UPDATE erp_project_delivery d SET service_type=p.service_type FROM erp_project p
WHERE p.id=d.project_id AND d.service_type IS NULL;
ALTER TABLE erp_project_delivery ALTER COLUMN service_type SET NOT NULL;
DO $$
BEGIN
  IF NOT EXISTS(SELECT FROM pg_constraint WHERE conrelid='erp_project_delivery'::regclass AND conname='fk_delivery_project_service') THEN
    ALTER TABLE erp_project_delivery ADD CONSTRAINT fk_delivery_project_service
      FOREIGN KEY(project_id,service_type) REFERENCES erp_project_service_number(project_id,service_type);
  END IF;
END;
$$;
-- Compatibility for older single-service clients inserting only the project id.
CREATE OR REPLACE FUNCTION erp_delivery_default_service() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.service_type IS NULL THEN
    SELECT min(service_type) INTO NEW.service_type FROM erp_project_service_number
    WHERE project_id=NEW.project_id HAVING count(*)=1;
  END IF;
  RETURN NEW;
END;
$$;
CREATE OR REPLACE TRIGGER trg_delivery_default_service BEFORE INSERT ON erp_project_delivery
  FOR EACH ROW EXECUTE FUNCTION erp_delivery_default_service();
COMMIT;
