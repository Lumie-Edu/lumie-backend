-- Capture only committed active-to-inactive transitions. Existing inactive rows have no known event time.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '60s';
LOCK TABLE students IN SHARE ROW EXCLUSIVE MODE;

CREATE TABLE IF NOT EXISTS student_withdrawal_capture (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    covered_from TIMESTAMPTZ NOT NULL
);

CREATE TABLE IF NOT EXISTS student_withdrawals (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    withdrawn_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT student_withdrawals_student_fk
        FOREIGN KEY (student_id, tenant_id) REFERENCES students(id, tenant_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_student_withdrawals_tenant_time
    ON student_withdrawals (tenant_id, withdrawn_at, id);

CREATE INDEX IF NOT EXISTS idx_student_withdrawals_student
    ON student_withdrawals (student_id, tenant_id);

ALTER TABLE student_withdrawals ENABLE ROW LEVEL SECURITY;
ALTER TABLE student_withdrawals FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON student_withdrawals;
CREATE POLICY tenant_isolation ON student_withdrawals
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint);

REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON student_withdrawal_capture FROM lumie_app;
GRANT SELECT ON student_withdrawal_capture TO lumie_app;
REVOKE UPDATE, DELETE, TRUNCATE ON student_withdrawals FROM lumie_app;
GRANT SELECT, INSERT ON student_withdrawals TO lumie_app;
GRANT USAGE ON SEQUENCE student_withdrawals_id_seq TO lumie_app;

CREATE OR REPLACE FUNCTION record_student_withdrawal()
RETURNS trigger LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
BEGIN
    INSERT INTO public.student_withdrawals(tenant_id, student_id)
    VALUES (NEW.tenant_id, NEW.id);
    RETURN NULL;
END
$$;

DROP TRIGGER IF EXISTS trg_record_student_withdrawal ON students;
CREATE TRIGGER trg_record_student_withdrawal
AFTER UPDATE OF is_active ON students
FOR EACH ROW WHEN (OLD.is_active IS TRUE AND NEW.is_active IS FALSE)
EXECUTE FUNCTION record_student_withdrawal();

-- The single row is tenant-independent metadata about this capture mechanism.
INSERT INTO student_withdrawal_capture(covered_from)
VALUES (clock_timestamp())
ON CONFLICT (singleton) DO NOTHING;
