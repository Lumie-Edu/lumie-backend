CREATE TABLE IF NOT EXISTS academy_assistant_schedules (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    request_key VARCHAR(128) NOT NULL,
    day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    minute_of_day SMALLINT NOT NULL CHECK (minute_of_day BETWEEN 0 AND 1439),
    reminder_text VARCHAR(500) NOT NULL CHECK (btrim(reminder_text) <> ''),
    next_run_at TIMESTAMPTZ NOT NULL,
    last_delivered_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_academy_assistant_schedule_conversation
        FOREIGN KEY (conversation_id, tenant_id)
        REFERENCES academy_assistant_conversations (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT uq_academy_assistant_schedule_request
        UNIQUE (tenant_id, conversation_id, owner_id, request_key)
);

CREATE INDEX IF NOT EXISTS idx_academy_assistant_schedules_due
    ON academy_assistant_schedules (tenant_id, next_run_at, id) WHERE cancelled_at IS NULL;

ALTER TABLE academy_assistant_schedules ENABLE ROW LEVEL SECURITY;
ALTER TABLE academy_assistant_schedules FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON academy_assistant_schedules
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint);

-- Older application versions continue creating user turns through the default value.
ALTER TABLE academy_assistant_turns
    ADD COLUMN IF NOT EXISTS origin VARCHAR(32) NOT NULL DEFAULT 'USER'
        CHECK (origin IN ('USER', 'SCHEDULE_DELIVERY', 'SCHEDULE_CONFIRMATION'));
