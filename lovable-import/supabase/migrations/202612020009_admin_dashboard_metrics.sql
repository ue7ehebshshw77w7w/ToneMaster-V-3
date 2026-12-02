-- Admin-only dashboard aggregates. The service-role-only RPC also validates the actor role.
create or replace function public.tm_admin_dashboard_metrics(p_actor_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = public
as $$
declare
  result jsonb;
begin
  if not exists (
    select 1 from public.tm_profiles
    where user_id = p_actor_id and role = 'admin'
  ) then
    raise exception 'Administrator access required';
  end if;

  select jsonb_build_object(
    'generatedAt', now(),
    'payments', jsonb_build_object(
      'total', (select count(*) from public.tm_payments),
      'completed', (select count(*) from public.tm_payments where status = 'completed'),
      'pending', (select count(*) from public.tm_payments where status in ('created','pending')),
      'refunded', (select count(*) from public.tm_payments where status = 'refunded'),
      'grossCompletedMinor', coalesce((select sum(amount_minor) from public.tm_payments where status = 'completed'), 0),
      'refundedMinor', coalesce((select sum(amount_minor) from public.tm_payments where status = 'refunded'), 0)
    ),
    'licenses', jsonb_build_object(
      'active', (select count(*) from public.tm_licenses where status = 'active'),
      'revoked', (select count(*) from public.tm_licenses where status = 'revoked'),
      'expired', (select count(*) from public.tm_licenses where status = 'expired')
    ),
    'devices', jsonb_build_object(
      'registered', (select count(*) from public.tm_devices),
      'active', (select count(*) from public.tm_devices where revoked_at is null),
      'revoked', (select count(*) from public.tm_devices where revoked_at is not null)
    ),
    'downloads', jsonb_build_object(
      'total', (select count(*) from public.tm_download_events),
      'last24Hours', (select count(*) from public.tm_download_events where downloaded_at >= now() - interval '24 hours')
    ),
    'support', jsonb_build_object(
      'open', (select count(*) from public.tm_support_tickets where status = 'open'),
      'inProgress', (select count(*) from public.tm_support_tickets where status = 'in_progress'),
      'resolved', (select count(*) from public.tm_support_tickets where status = 'resolved')
    ),
    'catalogue', jsonb_build_object(
      'publishedPacks', (select count(*) from public.tm_packs where published),
      'publishedReleases', (select count(*) from public.tm_app_releases where published)
    ),
    'recentPayments', coalesce((
      select jsonb_agg(to_jsonb(recent))
      from (
        select p.id, p.amount_minor, p.currency, p.status, p.created_at, p.completed_at,
          coalesce(profile.display_name, '') as customer_name
        from public.tm_payments p
        left join public.tm_profiles profile on profile.user_id = p.user_id
        order by p.created_at desc limit 10
      ) recent
    ), '[]'::jsonb)
  ) into result;

  return result;
end;
$$;

revoke all on function public.tm_admin_dashboard_metrics(uuid) from public, anon, authenticated;
grant execute on function public.tm_admin_dashboard_metrics(uuid) to service_role;
