ALTER TABLE erp_contract
  ADD COLUMN IF NOT EXISTS blank_batch UUID,
  ADD COLUMN IF NOT EXISTS blank_manager_id BIGINT REFERENCES erp_employee(id),
  ADD COLUMN IF NOT EXISTS blank_technical_id BIGINT REFERENCES erp_employee(id),
  ADD COLUMN IF NOT EXISTS blank_manager TEXT,
  ADD COLUMN IF NOT EXISTS blank_technical TEXT,
  ADD COLUMN IF NOT EXISTS blank_manager_certificate TEXT,
  ADD COLUMN IF NOT EXISTS blank_technical_certificate TEXT,
  ADD COLUMN IF NOT EXISTS blank_returned_at TIMESTAMP(3);
CREATE INDEX IF NOT EXISTS idx_erp_blank_batch ON erp_contract(blank_batch) WHERE blank_batch IS NOT NULL;
