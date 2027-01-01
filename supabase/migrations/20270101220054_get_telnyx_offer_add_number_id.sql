create or replace function public.get_telnyx_offer()
returns jsonb
language sql
stable security definer
set search_path to ''
as $function$
  select jsonb_build_object(
    'enabled', (select c.enabled from public.telnyx_config c where c.id = true),
    'voice_rate_per_min', (select c.voice_rate_per_min from public.telnyx_config c where c.id = true),
    'markup_percent', (select c.markup_percent from public.telnyx_config c where c.id = true),
    'wallet_balance', coalesce((select w.balance from public.wallets w where w.user_id = auth.uid()), 0),
    'numbers', coalesce((
      select jsonb_agg(jsonb_build_object('id', n.id, 'phone_number', n.phone_number, 'status', n.status, 'expires_at', n.expires_at, 'auto_renew', n.auto_renew) order by n.created_at desc)
      from public.telnyx_numbers n
      where n.user_id = auth.uid() and n.status = 'active'
    ), '[]'::jsonb)
  );
$function$;
