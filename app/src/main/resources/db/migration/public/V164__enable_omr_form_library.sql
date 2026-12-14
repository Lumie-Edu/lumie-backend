set local lock_timeout = '5s';

alter table omr_template_registrations alter column exam_id drop not null;
alter table omr_template_registrations add column if not exists name varchar(100);
alter table omr_template_registrations add constraint ck_omr_registration_owner
    check ((exam_id is null and name is not null and length(trim(name)) > 0)
        or (exam_id is not null and name is null));
