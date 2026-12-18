set local lock_timeout = '5s';
set local statement_timeout = '60s';

alter table omr_submissions add column handwriting_suggestions jsonb;
