-- 1) Helper: true when the caller is an anonymous (guest) session
create or replace function private.is_guest()
returns boolean
language sql
stable
set search_path to ''
as $$
  select coalesce((auth.jwt() ->> 'is_anonymous')::boolean, false);
$$;

revoke all on function private.is_guest() from public, anon;
grant execute on function private.is_guest() to authenticated;

-- 2) Inject the guard as the first statement of each listed plpgsql function
do $$
declare
  v_names text[] := array[
    'wallet_create_deposit_request_v3','wallet_submit_deposit_tx','transfer_wallet_balance',
    'direct_exchange_create','direct_exchange_submit_reference','direct_exchange_cancel',
    'bitcall_start_call','bitcall_start_trial_call','bitcall_trial_status','bitcall_unlock_trial_share',
    'user_extend_telnyx_number','toggle_telnyx_auto_renew','set_number_auto_renew',
    'claim_welcome_bonus','get_or_claim_welcome_gift','get_my_welcome_promo',
    'claim_earn_task','start_earn_task',
    'apply_referral_code','apply_deposit_promo_code','get_or_create_my_referral_code'
  ];
  v_name text;
  v_oid oid;
  v_def text;
  v_pos int;
  v_head text;
  v_tail text;
  v_guard text := 'begin if private.is_guest() then raise exception ''guest accounts cannot perform this action'' using errcode = ''42501''; end if;';
begin
  foreach v_name in array v_names loop
    for v_oid in
      select p.oid from pg_proc p
      join pg_namespace n on n.oid = p.pronamespace
      where n.nspname = 'public' and p.proname = v_name
        and p.prolang = (select oid from pg_language where lanname = 'plpgsql')
    loop
      v_def := pg_get_functiondef(v_oid);
      if v_def ~* 'is_guest\(\)' then
        raise notice 'already guarded: %', v_name;
        continue;
      end if;
      v_pos := strpos(v_def, 'AS $');
      if v_pos = 0 then raise exception 'no body marker in %', v_name; end if;
      v_head := substr(v_def, 1, v_pos - 1);
      v_tail := substr(v_def, v_pos);
      if v_tail !~* '\mbegin\M' then raise exception 'no begin keyword in %', v_name; end if;
      v_tail := regexp_replace(v_tail, '\mbegin\M', v_guard, 'i');
      execute v_head || v_tail;
      raise notice 'guarded: %', v_name;
    end loop;
  end loop;
end $$;
