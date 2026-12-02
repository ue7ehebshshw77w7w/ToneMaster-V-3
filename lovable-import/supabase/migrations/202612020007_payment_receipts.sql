-- Immutable payment receipts created automatically after verified payment completion.
create sequence if not exists public.tm_receipt_number_seq;

create table if not exists public.tm_payment_receipts (
  id uuid primary key default gen_random_uuid(),
  payment_id uuid not null unique references public.tm_payments(id) on delete restrict,
  user_id uuid not null references auth.users(id) on delete restrict,
  receipt_number text not null unique,
  product_code text not null,
  product_name text not null,
  amount_minor integer not null check (amount_minor >= 0),
  currency char(3) not null,
  provider text not null,
  provider_reference text,
  paid_at timestamptz not null,
  created_at timestamptz not null default now()
);

create index if not exists tm_payment_receipts_user_idx
on public.tm_payment_receipts(user_id, paid_at desc);

alter table public.tm_payment_receipts enable row level security;
drop policy if exists "payment receipts read own" on public.tm_payment_receipts;
create policy "payment receipts read own" on public.tm_payment_receipts
for select to authenticated using (user_id = auth.uid() or public.tm_is_admin());

grant select on public.tm_payment_receipts to authenticated;

create or replace function public.tm_create_payment_receipt()
returns trigger language plpgsql security definer
set search_path = public
as $$
declare
  product_row public.tm_products%rowtype;
  paid_time timestamptz;
  receipt_code text;
begin
  if new.status = 'completed' and (tg_op = 'INSERT' or old.status is distinct from 'completed') then
    select * into product_row from public.tm_products where id = new.product_id;
    if not found then
      raise exception 'Receipt product snapshot could not be created';
    end if;
    paid_time := coalesce(new.completed_at, now());
    receipt_code := 'TM-' || to_char(paid_time at time zone 'UTC', 'YYYYMMDD') || '-' ||
      lpad(nextval('public.tm_receipt_number_seq')::text, 6, '0');
    insert into public.tm_payment_receipts(
      payment_id, user_id, receipt_number, product_code, product_name,
      amount_minor, currency, provider, provider_reference, paid_at
    ) values (
      new.id, new.user_id, receipt_code, product_row.code, product_row.name,
      new.amount_minor, new.currency, new.provider, new.provider_capture_id, paid_time
    ) on conflict (payment_id) do nothing;
  end if;
  return new;
end;
$$;

drop trigger if exists tm_payment_receipt_created on public.tm_payments;
create trigger tm_payment_receipt_created
after insert or update of status on public.tm_payments
for each row execute function public.tm_create_payment_receipt();

-- Receipts are immutable snapshots. No customer insert/update/delete policy exists.

-- Backfill receipts for successful payments recorded before this migration.
insert into public.tm_payment_receipts(
  payment_id, user_id, receipt_number, product_code, product_name,
  amount_minor, currency, provider, provider_reference, paid_at
)
select p.id, p.user_id,
  'TM-' || to_char(coalesce(p.completed_at, p.updated_at) at time zone 'UTC', 'YYYYMMDD') || '-' ||
    lpad(nextval('public.tm_receipt_number_seq')::text, 6, '0'),
  pr.code, pr.name, p.amount_minor, p.currency, p.provider, p.provider_capture_id,
  coalesce(p.completed_at, p.updated_at)
from public.tm_payments p
join public.tm_products pr on pr.id = p.product_id
where p.status = 'completed'
  and not exists (select 1 from public.tm_payment_receipts r where r.payment_id = p.id)
on conflict (payment_id) do nothing;
