-- A verified selection survives attempt retries, then is minimized on successful completion.
-- The existing turn table and its FORCE RLS tenant policy own this private checkpoint.
ALTER TABLE IF EXISTS academy_assistant_turns
    ADD COLUMN IF NOT EXISTS selection_receipt_json JSONB;
