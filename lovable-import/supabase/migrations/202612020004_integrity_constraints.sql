-- Additional integrity constraints for one-time device-bound licence issuance.
create unique index if not exists tm_licenses_one_per_payment
on public.tm_licenses(payment_id) where payment_id is not null;

create unique index if not exists tm_licenses_one_active_per_device
on public.tm_licenses(device_id) where device_id is not null and status = 'active';

do $$ begin
  alter table public.tm_licenses
    add constraint tm_active_license_requires_device
    check (status <> 'active' or device_id is not null);
exception when duplicate_object then null; end $$;

drop policy if exists "support tickets create own" on public.tm_support_tickets;
create policy "support tickets create own" on public.tm_support_tickets
for insert to authenticated
with check (user_id = auth.uid() and status = 'open');
