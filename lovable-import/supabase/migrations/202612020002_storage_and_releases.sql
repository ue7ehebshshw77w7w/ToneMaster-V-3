-- Private pack and APK storage plus release metadata.
create table if not exists public.tm_app_releases (
  id uuid primary key default gen_random_uuid(),
  version_name text not null,
  version_code integer not null unique check (version_code > 0),
  release_channel text not null default 'stable' check (release_channel in ('stable','beta')),
  storage_path text not null,
  sha256 text not null,
  size_bytes bigint not null check (size_bytes > 0),
  release_notes text not null default '',
  minimum_supported_version integer not null default 1,
  mandatory boolean not null default false,
  published boolean not null default false,
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);
alter table public.tm_app_releases enable row level security;
drop policy if exists "published release metadata visible" on public.tm_app_releases;
create policy "published release metadata visible" on public.tm_app_releases
for select to anon, authenticated using (published = true or public.tm_is_admin());

insert into storage.buckets (id, name, public, file_size_limit)
values ('tonemaster-private', 'tonemaster-private', false, 3221225472)
on conflict (id) do update set public = false, file_size_limit = excluded.file_size_limit;

drop policy if exists "admins manage private ToneMaster files" on storage.objects;
create policy "admins manage private ToneMaster files" on storage.objects
for all to authenticated using (bucket_id = 'tonemaster-private' and public.tm_is_admin())
with check (bucket_id = 'tonemaster-private' and public.tm_is_admin());

-- Do not add a public SELECT policy. Downloads must be authorized by a server
-- function that checks purchase/entitlement, then returns a short-lived signed URL.
