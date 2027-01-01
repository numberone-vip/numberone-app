create table private.function_backup_20270101_overloads as
select p.oid::regprocedure::text as fn, pg_get_functiondef(p.oid) as def, p.proacl::text as acl, now() as saved_at
from pg_proc p
where p.oid in (
  'private.orders_assign_verified_order(text,text,text,date)'::regprocedure,
  'public.orders_assign_verified_order(text,text,text,date)'::regprocedure,
  'public.admin_set_binance_deposit_address(text)'::regprocedure,
  'public.admin_set_binance_deposit_address(text,text,numeric)'::regprocedure,
  'public.credit_binance_deposit_once(uuid,text,text,numeric,text)'::regprocedure
);
revoke all on private.function_backup_20270101_overloads from public, anon, authenticated;

drop function public.orders_assign_verified_order(text,text,text,date);
drop function private.orders_assign_verified_order(text,text,text,date);
drop function public.admin_set_binance_deposit_address(text);

create or replace function public.admin_set_binance_deposit_address(p_address text default null, p_network text default null, p_min_deposit numeric default null)
returns jsonb language plpgsql security definer set search_path to ''
as $function$
declare
  v_addr text := btrim(coalesce(p_address, ''));
  v_network text := nullif(btrim(p_network), '');
  v_old text;
  v_service boolean := coalesce(auth.jwt() ->> 'role', '') = 'service_role';
begin
  if not v_service and not (select private.is_admin()) then
    raise exception 'admin only' using errcode = '42501';
  end if;
  if v_addr !~ '^0x[0-9a-fA-F]{40}$' then
    raise exception 'invalid BEP20 address: must be 0x followed by 40 hex characters' using errcode = '22023';
  end if;
  select binance_bep20_address into v_old from public.app_settings where singleton;
  -- Omitted network / minimum keep their stored values.
  update public.app_settings
  set binance_bep20_address = v_addr,
      binance_network = coalesce(v_network, binance_network),
      min_deposit = coalesce(p_min_deposit, min_deposit),
      updated_at = now()
  where singleton;
  if not found then raise exception 'app_settings row missing' using errcode = 'P0002'; end if;
  -- Human changes are audited; the service path has no admin identity, so it is recorded via app_settings.updated_at.
  if not v_service then
    perform public.admin_log_action('payment.deposit_address', 'app_settings',
      'BEP20 deposit address changed from ' || coalesce(v_old, 'none') || ' to ' || v_addr);
  end if;
  return jsonb_build_object('ok', true, 'previous', v_old, 'current', v_addr);
end
$function$;

alter function public.credit_binance_deposit_once(uuid,text,text,numeric,text) set search_path = '';
