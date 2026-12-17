SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '60s';

ALTER TABLE omr_template_registrations ADD COLUMN validation_issues jsonb;
