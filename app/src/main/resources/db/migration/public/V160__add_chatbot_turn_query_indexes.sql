-- Build concurrently on the existing turn table so ordinary writes can continue.
-- On a retry, clear any invalid indexes left by an interrupted concurrent build.
set lock_timeout = '5s';
set statement_timeout = '60s';

drop index concurrently if exists public.idx_chatbot_turn_owner_recent;
create index concurrently idx_chatbot_turn_owner_recent
    on public.chatbot_turns (tenant_id, owner_id, created_at desc) include (origin);

drop index concurrently if exists public.idx_chatbot_turn_conversation_history;
create index concurrently idx_chatbot_turn_conversation_history
    on public.chatbot_turns (tenant_id, conversation_id, created_at desc, id desc);

reset statement_timeout;
reset lock_timeout;
