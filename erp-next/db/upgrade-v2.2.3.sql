-- Existing ERP Next only. Run before switching the API, safe to repeat.
BEGIN;
SET LOCAL lock_timeout = '5s';
CREATE TABLE IF NOT EXISTS erp_card_registration_history (
  card_id BIGINT NOT NULL REFERENCES erp_maintenance_card(id) ON DELETE CASCADE,
  file_id BIGINT NOT NULL,
  file_sha256 VARCHAR(64) NOT NULL,
  code VARCHAR(100) NOT NULL,
  printed BOOLEAN NOT NULL,
  sent BOOLEAN NOT NULL,
  replaced_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (card_id, file_id)
);

-- Keep the registration and fingerprint even after disposal of an unused PDF.
CREATE OR REPLACE FUNCTION erp_snapshot_card_registration() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO erp_card_registration_history(card_id,file_id,file_sha256,code,printed,sent)
    VALUES(OLD.id,OLD.file_id,(SELECT sha256 FROM erp_file_object WHERE id=OLD.file_id),
           OLD.code,OLD.printed,OLD.sent);
  NEW.printed := FALSE;
  NEW.sent := FALSE;
  RETURN NEW;
END;
$$;
CREATE OR REPLACE TRIGGER trg_card_pdf_changed BEFORE UPDATE OF file_id ON erp_maintenance_card
  FOR EACH ROW WHEN (OLD.file_id IS DISTINCT FROM NEW.file_id)
  EXECUTE FUNCTION erp_snapshot_card_registration();

CREATE OR REPLACE VIEW erp_current_maintenance_card AS
  SELECT DISTINCT ON (m.project_id) m.project_id,m.id,m.sent
  FROM erp_maintenance_card m JOIN erp_project p ON p.id=m.project_id
  WHERE m.starts_on=p.planned_start AND m.ends_on=p.planned_end
  ORDER BY m.project_id,m.id DESC;
COMMIT;
