-- Separate blank-template AI jobs from student grading jobs and queues.
-- Old callbacks must match the recorded source digest and registration generation.
set local lock_timeout = '5s';
set local statement_timeout = '60s';

create table if not exists omr_template_analysis_jobs (
    id               bigserial primary key,
    tenant_id        bigint not null,
    registration_id  bigint not null,
    version           bigint not null default 0,
    tenant_slug       varchar(100) not null,
    generation        bigint not null,
    source_key        varchar(500) not null,
    source_digest     varchar(64) not null,
    status            varchar(20) not null,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    constraint uq_omr_template_job_generation unique (tenant_id, registration_id, generation),
    constraint ck_omr_template_job_generation check (generation > 0),
    constraint ck_omr_template_job_status check (status in ('PENDING', 'COMPLETED', 'FAILED')),
    constraint fk_omr_template_job_tenant foreign key (tenant_id) references tenants(id) on delete cascade,
    constraint fk_omr_template_job_registration foreign key (registration_id, tenant_id)
        references omr_template_registrations(id, tenant_id) on delete cascade
);

alter table omr_template_analysis_jobs enable row level security;
alter table omr_template_analysis_jobs force row level security;
drop policy if exists tenant_isolation on omr_template_analysis_jobs;
create policy tenant_isolation on omr_template_analysis_jobs
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint);
grant select, insert, update, delete on omr_template_analysis_jobs to lumie_app;
grant usage, select on sequence omr_template_analysis_jobs_id_seq to lumie_app;
