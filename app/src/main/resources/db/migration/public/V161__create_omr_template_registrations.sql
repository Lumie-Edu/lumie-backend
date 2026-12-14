-- Exam-scoped blank OMR drafts and the last explicitly confirmed layout.
-- Existing student-answer grading is unaffected. Deleting an exam or tenant
-- removes the registration; source-object cleanup is handled by the file owner.
set local lock_timeout = '5s';
set local statement_timeout = '60s';

create table if not exists omr_template_registrations (
    id                       bigserial primary key,
    tenant_id                bigint not null,
    exam_id                  bigint not null,
    version                  bigint not null default 0,
    generation               bigint not null default 0,
    status                   varchar(20) not null,
    draft_source_key         varchar(500),
    draft_source_digest      varchar(64),
    draft_document           jsonb,
    confirmed_source_key     varchar(500),
    confirmed_source_digest  varchar(64),
    confirmed_document       jsonb,
    confirmed_phone_mapping  jsonb,
    created_at               timestamptz not null default now(),
    updated_at               timestamptz not null default now(),
    constraint uq_omr_template_tenant_exam unique (tenant_id, exam_id),
    constraint uq_omr_template_id_tenant unique (id, tenant_id),
    constraint ck_omr_template_status check (status in ('NEW', 'ANALYZING', 'DRAFT', 'FAILED', 'CONFIRMED')),
    constraint ck_omr_template_generation check (generation >= 0),
    constraint fk_omr_template_tenant foreign key (tenant_id) references tenants(id) on delete cascade,
    constraint fk_omr_template_exam foreign key (exam_id, tenant_id) references exams(id, tenant_id) on delete cascade
);

alter table omr_template_registrations enable row level security;
alter table omr_template_registrations force row level security;
drop policy if exists tenant_isolation on omr_template_registrations;
create policy tenant_isolation on omr_template_registrations
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);
grant select, insert, update, delete on omr_template_registrations to lumie_app;
grant usage, select on sequence omr_template_registrations_id_seq to lumie_app;
