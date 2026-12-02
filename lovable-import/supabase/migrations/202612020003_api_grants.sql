-- Explicit PostgREST grants. RLS policies remain the row-level security boundary.
grant usage on schema public to anon, authenticated;

grant select on public.tm_products to anon, authenticated;
grant select on public.tm_packs to anon, authenticated;
grant select on public.tm_announcements to anon, authenticated;
grant select on public.tm_app_releases to anon, authenticated;

grant select, update on public.tm_profiles to authenticated;
grant select on public.tm_devices to authenticated;
grant select on public.tm_payments to authenticated;
grant select on public.tm_licenses to authenticated;
grant select on public.tm_pack_entitlements to authenticated;
grant select on public.tm_download_events to authenticated;
grant select, insert on public.tm_support_tickets to authenticated;
grant select on public.tm_support_messages to authenticated;
grant select on public.tm_admin_audit to authenticated;

grant execute on function public.tm_is_admin() to anon, authenticated;
