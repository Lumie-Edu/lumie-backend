set local lock_timeout = '5s';
set local statement_timeout = '60s';

alter table omr_template_registrations add column source_form_id bigint;
alter table omr_template_registrations add constraint fk_omr_registration_source_form
    foreign key (source_form_id, tenant_id)
    references omr_template_registrations(id, tenant_id) on delete restrict;
alter table omr_template_registrations add constraint ck_omr_source_form_owner
    check (source_form_id is null or (exam_id is not null and source_form_id <> id));
create index ix_omr_registration_source_form
    on omr_template_registrations(tenant_id, source_form_id)
    where source_form_id is not null;

-- Link only an unambiguous, unchanged library original in the same tenant.
with sources as (
    select target.id as target_id, min(source.id) as source_id
    from omr_template_registrations target
    join omr_template_registrations source
      on source.tenant_id = target.tenant_id and source.exam_id is null
     and source.status = 'CONFIRMED'
     and source.confirmed_source_key = target.confirmed_source_key
     and source.confirmed_source_digest = target.confirmed_source_digest
     and source.confirmed_document = target.confirmed_document
     and source.confirmed_phone_mapping = target.confirmed_phone_mapping
    where target.exam_id is not null and target.status = 'CONFIRMED'
    group by target.id having count(*) = 1
)
update omr_template_registrations target
set source_form_id = sources.source_id,
    draft_document = null, draft_source_key = null, draft_source_digest = null,
    confirmed_document = null, confirmed_phone_mapping = null,
    confirmed_source_key = null, confirmed_source_digest = null
from sources where target.id = sources.target_id;
