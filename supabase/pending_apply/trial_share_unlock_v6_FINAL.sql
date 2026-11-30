-- ============================================================================
-- Number One — Share-to-unlock for the free 10-second trial (v6). FINAL FOR REVIEW.
-- Apply AFTER bitcall_free_trial_v5_FINAL.sql.
--
-- Honest limit: Android does not tell the app whether the share was completed.
-- The app records an unlock when the user returns from the share sheet. This is a
-- growth step, not a security control. The real protections stay in force:
-- one trial per account, one per device, 10 seconds, zero cost.
-- ============================================================================

begin;

create table if not exists public.trial_share_unlocks (
  user_id      uuid primary key references auth.users(id) on delete cascade,
  device_id    text not null unique,
  unlocked_at  timestamptz not null default now()
);
alter table public.trial_share_unlocks enable row level security;
-- No policies on purpose.

-- Record the unlock. One per account, one per device.
create or replace function public.bitcall_unlock_trial_share(p_device_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_device text := btrim(coalesce(p_device_id, ''));
begin
  if v_uid is null then raise exception 'not authenticated'; end if;
  if length(v_device) < 8 then raise exception 'device unknown'; end if;

  if exists (select 1 from public.bitcall_trials t where t.user_id = v_uid or t.device_id = v_device) then
    raise exception 'trial already used';
  end if;

  if exists (select 1 from public.trial_share_unlocks u where u.user_id = v_uid) then
    return jsonb_build_object('ok', true, 'already', true);
  end if;

  begin
    insert into public.trial_share_unlocks (user_id, device_id) values (v_uid, v_device);
  exception when unique_violation then
    raise exception 'device already unlocked by another account';
  end;

  return jsonb_build_object('ok', true, 'already', false);
end;
$$;

-- Eligibility now also requires the share unlock. Everything else is unchanged from v5.
create or replace function public.bitcall_trial_status(p_device_id text)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_confirmed boolean;
  v_balance numeric;
begin
  if v_uid is null then return jsonb_build_object('eligible', false, 'reason', 'not_signed_in'); end if;
  if coalesce(length(btrim(p_device_id)), 0) < 8 then
    return jsonb_build_object('eligible', false, 'reason', 'device_unknown');
  end if;

  select (u.email_confirmed_at is not null) into v_confirmed from auth.users u where u.id = v_uid;
  if not coalesce(v_confirmed, false) then
    return jsonb_build_object('eligible', false, 'reason', 'email_not_confirmed');
  end if;

  if exists (select 1 from public.bitcall_trials t where t.user_id = v_uid or t.device_id = btrim(p_device_id)) then
    return jsonb_build_object('eligible', false, 'reason', 'trial_used');
  end if;
  if exists (select 1 from public.bitcall_call_sessions s where s.user_id = v_uid and s.answered_at is not null) then
    return jsonb_build_object('eligible', false, 'reason', 'has_answered_calls');
  end if;
  if exists (select 1 from public.wallet_transactions w where w.user_id = v_uid and w.transaction_type = 'deposit') then
    return jsonb_build_object('eligible', false, 'reason', 'has_deposits');
  end if;

  select coalesce(w.balance, 0) into v_balance from public.wallets w where w.user_id = v_uid;
  if coalesce(v_balance, 0) >= 0.05 then
    return jsonb_build_object('eligible', false, 'reason', 'balance_not_low');
  end if;

  if not exists (select 1 from public.trial_share_unlocks u where u.user_id = v_uid) then
    return jsonb_build_object('eligible', false, 'reason', 'share_required');
  end if;

  return jsonb_build_object('eligible', true, 'reason', 'ok', 'max_seconds', 10);
end;
$$;

revoke all on table public.trial_share_unlocks from public, anon, authenticated;
revoke all on function public.bitcall_unlock_trial_share(text) from public, anon;
grant execute on function public.bitcall_unlock_trial_share(text) to authenticated;

commit;
