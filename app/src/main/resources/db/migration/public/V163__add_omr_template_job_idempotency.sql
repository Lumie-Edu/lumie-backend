-- V162 may already contain jobs; backfill one distinct key per legacy job.
set local lock_timeout = '5s';
set local statement_timeout = '60s';

alter table omr_template_analysis_jobs add column idempotency_key varchar(100);

-- FORCE RLS also applies to the table owner. Visit each tenant in its own
-- context so this works for a non-BYPASSRLS migration role as well.
do $$
declare
    tenant record;
    previous_tenant text := current_setting('app.tenant_id', true);
begin
    for tenant in select id from tenants loop
        perform set_config('app.tenant_id', tenant.id::text, true);
        update omr_template_analysis_jobs
           set idempotency_key = 'legacy-migration-' || id::text
         where tenant_id = tenant.id and idempotency_key is null;
    end loop;
    perform set_config('app.tenant_id', coalesce(previous_tenant, ''), true);
end $$;

alter table omr_template_analysis_jobs alter column idempotency_key set not null;
alter table omr_template_analysis_jobs add constraint uq_omr_template_job_request
    unique (tenant_id, registration_id, idempotency_key);
