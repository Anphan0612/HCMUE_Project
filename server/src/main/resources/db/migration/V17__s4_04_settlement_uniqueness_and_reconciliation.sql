-- =========================================================================
-- Flyway Migration V17: S4-04 Settlement Uniqueness & Reconciliation Trace
-- Additive only (V1-V16 remain untouched).
-- =========================================================================

-- 1. Link immutable settlement journals directly to submissions on INSERT
--    (never UPDATE ledger_journals due to trg_ledger_journals_immutable).
ALTER TABLE ledger_journals
    ADD COLUMN IF NOT EXISTS submission_id BIGINT REFERENCES submissions(id) ON DELETE RESTRICT;

-- 2. Engine-level guard: at most one final decision journal (approve OR reject) per submission
CREATE UNIQUE INDEX IF NOT EXISTS uk_ledger_journals_submission_final_decision
    ON ledger_journals (submission_id)
    WHERE submission_id IS NOT NULL
      AND event_type IN ('SUBMISSION_APPROVE', 'SUBMISSION_REJECT');

-- 3. Lookup index for audit traceability and reconciliation
CREATE INDEX IF NOT EXISTS idx_ledger_journals_submission_id
    ON ledger_journals (submission_id)
    WHERE submission_id IS NOT NULL;
