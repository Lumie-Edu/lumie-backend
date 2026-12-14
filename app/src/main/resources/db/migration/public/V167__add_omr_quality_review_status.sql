-- Developer-only golden review labels remain tenant-scoped with their OMR submissions.
ALTER TABLE omr_submissions
    ADD COLUMN IF NOT EXISTS quality_review_status varchar(8),
    ADD COLUMN IF NOT EXISTS quality_reviewed_at timestamptz;

ALTER TABLE omr_submissions
    DROP CONSTRAINT IF EXISTS ck_omr_submissions_quality_review_status;
ALTER TABLE omr_submissions
    ADD CONSTRAINT ck_omr_submissions_quality_review_status
        CHECK (quality_review_status IS NULL OR quality_review_status IN ('GOOD', 'BAD', 'UNSURE'));

CREATE INDEX IF NOT EXISTS idx_omr_submissions_tenant_quality_review
    ON omr_submissions (tenant_id, quality_review_status, created_at, id)
    WHERE grading_status = 'SUCCEEDED' AND omr_image_key IS NOT NULL;
