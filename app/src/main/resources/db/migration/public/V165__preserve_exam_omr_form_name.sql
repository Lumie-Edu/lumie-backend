set local lock_timeout = '5s';
set local statement_timeout = '60s';

alter table omr_template_registrations add column source_form_name varchar(100);

with source_names as (
    select tenant_id, confirmed_source_key, min(name) as name
    from omr_template_registrations
    where exam_id is null and confirmed_source_key is not null
    group by tenant_id, confirmed_source_key
    having count(distinct name) = 1
)
update omr_template_registrations target
set source_form_name = source.name
from source_names source
where target.exam_id is not null
  and target.tenant_id = source.tenant_id
  and target.confirmed_source_key = source.confirmed_source_key;
