-- Private activation-attempt ledger for rate limiting sensitive licence issuance.
create table if not exists public.tm_activation_attempts (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  payment_id uuid references public.tm_payments(id) on delete set null,
  device_code text not null,
  created_at timestamptz not null default now()
);
create index if not exists tm_activation_attempts_user_idx
on public.tm_activation_attempts(user_id, created_at desc);
alter table public.tm_activation_attempts enable row level security;
-- No client policies or grants. Only trusted Edge Functions using service role may read/write.
