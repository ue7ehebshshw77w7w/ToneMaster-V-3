-- Keep the original ticket message as the first item in the conversation thread.
create or replace function public.tm_seed_support_conversation()
returns trigger language plpgsql security definer
set search_path = public
as $$
begin
  insert into public.tm_support_messages(ticket_id, sender_id, sender_is_admin, message, created_at)
  values (new.id, new.user_id, false, new.message, new.created_at);
  return new;
end;
$$;

drop trigger if exists tm_support_ticket_seed_message on public.tm_support_tickets;
create trigger tm_support_ticket_seed_message
after insert on public.tm_support_tickets
for each row execute function public.tm_seed_support_conversation();

-- Backfill tickets created before this trigger was installed.
insert into public.tm_support_messages(ticket_id, sender_id, sender_is_admin, message, created_at)
select t.id, t.user_id, false, t.message, t.created_at
from public.tm_support_tickets t
where not exists (
  select 1 from public.tm_support_messages m
  where m.ticket_id = t.id and m.sender_id = t.user_id and m.sender_is_admin = false
    and m.created_at = t.created_at and m.message = t.message
);
