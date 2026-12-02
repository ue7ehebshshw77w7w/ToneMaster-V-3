-- Customer account dashboard indexes and support conversation integrity.
create index if not exists tm_support_messages_ticket_idx
on public.tm_support_messages(ticket_id, created_at asc);
create index if not exists tm_support_messages_sender_idx
on public.tm_support_messages(sender_id, created_at desc);
create index if not exists tm_pack_entitlements_user_idx
on public.tm_pack_entitlements(user_id, granted_at desc);
create index if not exists tm_licenses_device_idx
on public.tm_licenses(device_id, status);
create index if not exists tm_payments_status_created_idx
on public.tm_payments(status, created_at desc);

do $$ begin
  alter table public.tm_support_messages
    add constraint tm_support_message_length
    check (char_length(message) between 2 and 5000);
exception when duplicate_object then null; end $$;

do $$ begin
  alter table public.tm_support_tickets
    add constraint tm_support_subject_length
    check (char_length(subject) between 3 and 120);
exception when duplicate_object then null; end $$;
