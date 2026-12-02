-- ToneMaster production backend foundation for Lovable/Supabase
-- Run once in the Supabase SQL editor after Lovable creates the project.
-- Never put the Supabase service-role key or PayPal secret in the Android app.

create extension if not exists pgcrypto;

do $$ begin
  create type public.tm_user_role as enum ('customer', 'admin');
exception when duplicate_object then null; end $$;

do $$ begin
  create type public.tm_pack_kind as enum ('instrument', 'beat');
exception when duplicate_object then null; end $$;

do $$ begin
  create type public.tm_license_status as enum ('pending', 'active', 'revoked', 'expired');
exception when duplicate_object then null; end $$;

do $$ begin
  create type public.tm_payment_status as enum ('created', 'pending', 'completed', 'failed', 'refunded', 'cancelled');
exception when duplicate_object then null; end $$;

create table if not exists public.tm_profiles (
  user_id uuid primary key references auth.users(id) on delete cascade,
  display_name text not null default '',
  phone text,
  role public.tm_user_role not null default 'customer',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint tm_profiles_display_name_len check (char_length(display_name) <= 100)
);

create table if not exists public.tm_devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_code text not null unique,
  platform text not null default 'android',
  app_version text,
  device_label text,
  last_seen_at timestamptz not null default now(),
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  constraint tm_devices_code_len check (char_length(device_code) between 6 and 80)
);

create table if not exists public.tm_products (
  id uuid primary key default gen_random_uuid(),
  code text not null unique,
  name text not null,
  description text not null default '',
  price_minor integer not null check (price_minor >= 0),
  currency char(3) not null default 'ZAR',
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

insert into public.tm_products (code, name, description, price_minor, currency)
values ('TONEMASTER_V3', 'ToneMaster V3', 'Native Android music workstation licence', 40000, 'ZAR')
on conflict (code) do update set name = excluded.name, price_minor = excluded.price_minor, currency = excluded.currency;

create table if not exists public.tm_payments (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete restrict,
  product_id uuid not null references public.tm_products(id) on delete restrict,
  provider text not null default 'paypal',
  provider_order_id text unique,
  provider_capture_id text unique,
  amount_minor integer not null check (amount_minor >= 0),
  currency char(3) not null default 'ZAR',
  status public.tm_payment_status not null default 'created',
  provider_payload jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  completed_at timestamptz
);

create table if not exists public.tm_licenses (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete restrict,
  device_id uuid references public.tm_devices(id) on delete set null,
  product_id uuid not null references public.tm_products(id) on delete restrict,
  payment_id uuid references public.tm_payments(id) on delete restrict,
  status public.tm_license_status not null default 'pending',
  key_hash text unique,
  signed_payload jsonb,
  signature_b64 text,
  issued_at timestamptz,
  expires_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.tm_packs (
  id uuid primary key default gen_random_uuid(),
  kind public.tm_pack_kind not null,
  slug text not null unique,
  title text not null,
  description text not null default '',
  version integer not null default 1 check (version > 0),
  storage_path text not null,
  sha256 text not null,
  size_bytes bigint not null check (size_bytes >= 0),
  sample_or_loop_count integer not null default 0 check (sample_or_loop_count >= 0),
  min_app_version text not null default '3.0.0',
  published boolean not null default false,
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.tm_pack_entitlements (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  pack_id uuid not null references public.tm_packs(id) on delete cascade,
  payment_id uuid references public.tm_payments(id) on delete set null,
  granted_at timestamptz not null default now(),
  unique(user_id, pack_id)
);

create table if not exists public.tm_download_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  pack_id uuid not null references public.tm_packs(id) on delete cascade,
  device_id uuid references public.tm_devices(id) on delete set null,
  downloaded_at timestamptz not null default now(),
  app_version text
);

create table if not exists public.tm_announcements (
  id uuid primary key default gen_random_uuid(),
  title text not null,
  body text not null,
  severity text not null default 'info' check (severity in ('info','notice','urgent')),
  published boolean not null default false,
  starts_at timestamptz,
  ends_at timestamptz,
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);

create table if not exists public.tm_support_tickets (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  subject text not null,
  message text not null,
  status text not null default 'open' check (status in ('open','in_progress','resolved','closed')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.tm_support_messages (
  id uuid primary key default gen_random_uuid(),
  ticket_id uuid not null references public.tm_support_tickets(id) on delete cascade,
  sender_id uuid references auth.users(id) on delete set null,
  sender_is_admin boolean not null default false,
  message text not null,
  created_at timestamptz not null default now()
);

create table if not exists public.tm_admin_audit (
  id uuid primary key default gen_random_uuid(),
  actor_id uuid references auth.users(id) on delete set null,
  action text not null,
  target_table text not null,
  target_id uuid,
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists tm_devices_user_idx on public.tm_devices(user_id);
create index if not exists tm_licenses_user_idx on public.tm_licenses(user_id, status);
create index if not exists tm_payments_user_idx on public.tm_payments(user_id, created_at desc);
create index if not exists tm_packs_published_idx on public.tm_packs(kind, published);
create index if not exists tm_downloads_user_idx on public.tm_download_events(user_id, downloaded_at desc);
create index if not exists tm_support_user_idx on public.tm_support_tickets(user_id, created_at desc);

create or replace function public.tm_is_admin()
returns boolean language sql stable security definer
set search_path = public
as $$
  select exists (
    select 1 from public.tm_profiles p
    where p.user_id = auth.uid() and p.role = 'admin'
  );
$$;

create or replace function public.tm_create_profile()
returns trigger language plpgsql security definer
set search_path = public
as $$
begin
  insert into public.tm_profiles(user_id, display_name)
  values (new.id, coalesce(new.raw_user_meta_data->>'full_name', new.raw_user_meta_data->>'name', ''))
  on conflict (user_id) do nothing;
  return new;
end;
$$;

drop trigger if exists tm_auth_user_created on auth.users;
create trigger tm_auth_user_created after insert on auth.users
for each row execute procedure public.tm_create_profile();

alter table public.tm_profiles enable row level security;
alter table public.tm_devices enable row level security;
alter table public.tm_products enable row level security;
alter table public.tm_payments enable row level security;
alter table public.tm_licenses enable row level security;
alter table public.tm_packs enable row level security;
alter table public.tm_pack_entitlements enable row level security;
alter table public.tm_download_events enable row level security;
alter table public.tm_announcements enable row level security;
alter table public.tm_support_tickets enable row level security;
alter table public.tm_support_messages enable row level security;
alter table public.tm_admin_audit enable row level security;

drop policy if exists "profile read own" on public.tm_profiles;
create policy "profile read own" on public.tm_profiles for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());
drop policy if exists "profile update own" on public.tm_profiles;
create policy "profile update own" on public.tm_profiles for update to authenticated
using (user_id = auth.uid()) with check (user_id = auth.uid() and role = 'customer');

drop policy if exists "devices read own" on public.tm_devices;
create policy "devices read own" on public.tm_devices for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());

drop policy if exists "products read active" on public.tm_products;
create policy "products read active" on public.tm_products for select to anon, authenticated
using (active = true or public.tm_is_admin());

drop policy if exists "payments read own" on public.tm_payments;
create policy "payments read own" on public.tm_payments for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());

drop policy if exists "licenses read own" on public.tm_licenses;
create policy "licenses read own" on public.tm_licenses for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());

drop policy if exists "published packs visible" on public.tm_packs;
create policy "published packs visible" on public.tm_packs for select to anon, authenticated
using (published = true or public.tm_is_admin());

drop policy if exists "entitlements read own" on public.tm_pack_entitlements;
create policy "entitlements read own" on public.tm_pack_entitlements for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());

drop policy if exists "downloads read own" on public.tm_download_events;
create policy "downloads read own" on public.tm_download_events for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());

drop policy if exists "announcements visible" on public.tm_announcements;
create policy "announcements visible" on public.tm_announcements for select to anon, authenticated
using (published = true and (starts_at is null or starts_at <= now()) and (ends_at is null or ends_at > now()) or public.tm_is_admin());

drop policy if exists "support tickets read own" on public.tm_support_tickets;
create policy "support tickets read own" on public.tm_support_tickets for select to authenticated
using (user_id = auth.uid() or public.tm_is_admin());
drop policy if exists "support tickets create own" on public.tm_support_tickets;
create policy "support tickets create own" on public.tm_support_tickets for insert to authenticated
with check (user_id = auth.uid());
drop policy if exists "support messages read own ticket" on public.tm_support_messages;
create policy "support messages read own ticket" on public.tm_support_messages for select to authenticated
using (exists (select 1 from public.tm_support_tickets t where t.id = ticket_id and t.user_id = auth.uid()) or public.tm_is_admin());

drop policy if exists "admin audit only" on public.tm_admin_audit;
create policy "admin audit only" on public.tm_admin_audit for select to authenticated
using (public.tm_is_admin());

-- The app client receives no INSERT/UPDATE/DELETE policies for payments, licences,
-- pack storage, entitlements, admin roles or audit rows. Trusted Edge Functions
-- using the service-role key must perform those operations after verifying auth
-- and payment-provider webhooks.
