BEGIN;
SET LOCAL lock_timeout = '5s';

DO $$
DECLARE
  old_pk name;
BEGIN
  SELECT conname INTO old_pk FROM pg_constraint
    WHERE conrelid = 'erp_project_delivery_photo'::regclass AND contype = 'p'
      AND pg_get_constraintdef(oid) = 'PRIMARY KEY (file_id)';
  IF old_pk IS NOT NULL THEN
    EXECUTE format('ALTER TABLE erp_project_delivery_photo DROP CONSTRAINT %I', old_pk);
  END IF;
  IF NOT EXISTS (SELECT FROM pg_constraint
                 WHERE conrelid = 'erp_project_delivery_photo'::regclass AND contype = 'p') THEN
    ALTER TABLE erp_project_delivery_photo ADD PRIMARY KEY (delivery_id, file_id);
  END IF;
END $$;

ALTER TABLE erp_project_delivery_photo
  DROP CONSTRAINT IF EXISTS erp_project_delivery_photo_kind_check,
  DROP CONSTRAINT IF EXISTS ck_project_delivery_photo_kind;
ALTER TABLE erp_project_delivery_photo ADD CONSTRAINT ck_project_delivery_photo_kind
  CHECK (kind IN ('report', 'signature', 'delivery'));
CREATE INDEX IF NOT EXISTS idx_project_delivery_photo_file ON erp_project_delivery_photo(file_id);
COMMIT;
