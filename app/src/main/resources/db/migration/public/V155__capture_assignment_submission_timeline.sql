-- Capture the stored roster and submission state without keeping scores, text, or attachments.
-- The migration snapshot establishes the first supported instant for existing assignments.
-- No state before that instant is reconstructed from legacy timestamps.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '60s';

-- Block mutations while taking the baseline and installing the write-time capture.
-- Read-only traffic can continue.
LOCK TABLE assignments, assignment_recipients, assignment_submissions IN SHARE ROW EXCLUSIVE MODE;

CREATE TABLE IF NOT EXISTS assignment_submission_timeline (
    event_id BIGSERIAL PRIMARY KEY,
    assignment_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    student_id BIGINT,
    change_kind TEXT NOT NULL,
    present BOOLEAN NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    write_xid XID8 NOT NULL DEFAULT pg_current_xact_id(),
    CONSTRAINT assignment_submission_timeline_assignment_fk
        FOREIGN KEY (assignment_id, tenant_id) REFERENCES assignments(id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT assignment_submission_timeline_change_check CHECK (
        (change_kind = 'COVERAGE' AND student_id IS NULL AND present)
        OR (change_kind IN ('RECIPIENT', 'SUBMITTED') AND student_id IS NOT NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_assignment_submission_timeline_as_of
    ON assignment_submission_timeline (tenant_id, assignment_id, recorded_at);
CREATE INDEX IF NOT EXISTS idx_assignment_submission_timeline_transaction
    ON assignment_submission_timeline (tenant_id, assignment_id, write_xid, recorded_at);

ALTER TABLE assignment_submission_timeline ENABLE ROW LEVEL SECURITY;
ALTER TABLE assignment_submission_timeline FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS tenant_isolation ON assignment_submission_timeline;
CREATE POLICY tenant_isolation ON assignment_submission_timeline
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint);

GRANT SELECT, INSERT ON assignment_submission_timeline TO lumie_app;
REVOKE UPDATE, DELETE ON assignment_submission_timeline FROM lumie_app;
GRANT USAGE ON SEQUENCE assignment_submission_timeline_event_id_seq TO lumie_app;

WITH baseline AS MATERIALIZED (SELECT clock_timestamp() AS covered_from)
INSERT INTO assignment_submission_timeline
    (assignment_id, tenant_id, student_id, change_kind, present, recorded_at)
SELECT assignment.id, assignment.tenant_id, NULL::bigint, 'COVERAGE', true, baseline.covered_from
FROM assignments assignment CROSS JOIN baseline
UNION ALL
SELECT recipient.assignment_id, recipient.tenant_id, recipient.student_id, 'RECIPIENT', true, baseline.covered_from
FROM assignment_recipients recipient CROSS JOIN baseline
UNION ALL
SELECT submission.assignment_id, submission.tenant_id, submission.student_id, 'SUBMITTED', true, baseline.covered_from
FROM assignment_submissions submission CROSS JOIN baseline
WHERE submission.student_id IS NOT NULL AND submission.status <> 'PENDING';

CREATE OR REPLACE FUNCTION record_assignment_submission_timeline_coverage()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
BEGIN
    INSERT INTO public.assignment_submission_timeline (assignment_id, tenant_id, change_kind, present)
    VALUES (NEW.id, NEW.tenant_id, 'COVERAGE', true);
    RETURN NULL;
END
$$;

CREATE OR REPLACE FUNCTION record_assignment_submission_timeline_change()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public
AS $$
DECLARE
    kind TEXT := TG_ARGV[0];
    before_present BOOLEAN := false;
    after_present BOOLEAN := false;
    same_member BOOLEAN := false;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        before_present := OLD.student_id IS NOT NULL;
        IF kind = 'SUBMITTED' THEN
            before_present := before_present AND OLD.status <> 'PENDING';
        END IF;
    END IF;

    IF TG_OP <> 'DELETE' THEN
        after_present := NEW.student_id IS NOT NULL;
        IF kind = 'SUBMITTED' THEN
            after_present := after_present AND NEW.status <> 'PENDING';
        END IF;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        same_member := (OLD.tenant_id, OLD.assignment_id, OLD.student_id)
            IS NOT DISTINCT FROM (NEW.tenant_id, NEW.assignment_id, NEW.student_id);
    END IF;

    IF before_present AND NOT (after_present AND same_member) THEN
        -- A parent cascade removes its timeline, so do not recreate child events during that cascade.
        INSERT INTO public.assignment_submission_timeline
            (assignment_id, tenant_id, student_id, change_kind, present)
        SELECT OLD.assignment_id, OLD.tenant_id, OLD.student_id, kind, false
        WHERE EXISTS (
            SELECT 1 FROM public.assignments assignment
            WHERE assignment.id = OLD.assignment_id AND assignment.tenant_id = OLD.tenant_id
        );
    END IF;

    IF after_present AND NOT (before_present AND same_member) THEN
        INSERT INTO public.assignment_submission_timeline
            (assignment_id, tenant_id, student_id, change_kind, present)
        VALUES (NEW.assignment_id, NEW.tenant_id, NEW.student_id, kind, true);
    END IF;

    RETURN NULL;
END
$$;

DROP TRIGGER IF EXISTS trg_record_assignment_timeline_coverage ON assignments;
CREATE TRIGGER trg_record_assignment_timeline_coverage
AFTER INSERT ON assignments
FOR EACH ROW EXECUTE FUNCTION record_assignment_submission_timeline_coverage();

DROP TRIGGER IF EXISTS trg_record_assignment_timeline_recipient ON assignment_recipients;
CREATE TRIGGER trg_record_assignment_timeline_recipient
AFTER INSERT OR UPDATE OF tenant_id, assignment_id, student_id OR DELETE ON assignment_recipients
FOR EACH ROW EXECUTE FUNCTION record_assignment_submission_timeline_change('RECIPIENT');

DROP TRIGGER IF EXISTS trg_record_assignment_timeline_submission ON assignment_submissions;
CREATE TRIGGER trg_record_assignment_timeline_submission
AFTER INSERT OR UPDATE OF tenant_id, assignment_id, student_id, status OR DELETE ON assignment_submissions
FOR EACH ROW EXECUTE FUNCTION record_assignment_submission_timeline_change('SUBMITTED');
