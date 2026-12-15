ALTER TABLE omr_submissions
    ADD COLUMN IF NOT EXISTS image_sha256 varchar(64);

ALTER TABLE omr_submissions
    DROP CONSTRAINT IF EXISTS ck_omr_submissions_image_sha256;
ALTER TABLE omr_submissions
    ADD CONSTRAINT ck_omr_submissions_image_sha256
        CHECK (image_sha256 IS NULL OR image_sha256 ~ '^[0-9a-f]{64}$');

CREATE INDEX IF NOT EXISTS idx_omr_submissions_tenant_image_sha256
    ON omr_submissions (tenant_id, image_sha256, id)
    WHERE image_sha256 IS NOT NULL;
