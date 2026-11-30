-- ============================================================================
-- Number One — One-time free 10-second trial call (v5). FINAL FOR REVIEW.
-- Apply AFTER bitcall_no_answer_fee_v4_FINAL.sql (this file replaces its finalize).
--
-- Eligibility (all required, checked on the server):
--   * signed in, confirmed email
--   * balance below 0.05 USDT
--   * never answered a call, never made a deposit
--   * this account has never used a trial, and neither has this device_id
--   * no other call in progress
--
-- Trial rules:
--   * Talk time is capped at 10 seconds by the server at answer time.
--   * The trial costs 0.00 USDT, answered or not, and never uses the wallet.
--   * Recorded at start: user_id and device_id, both unique, so one trial each, forever.
-- ============================================================================

begin;

-- 1) One-time trial registry. Unique on user AND device.
create table if not exists public.bitcall_trials (
  user_id      uuid primary key references auth.users(id) on delete cascade,
  device_id    text not null unique,
  call_ref     uuid unique,
  destination  text not null,
  created_at   timestamptz not null default now()
);
alter table public.bitcall_trials enable row level security;
-- No policies on purpose.

alter table public.bitcall_call_sessions
  add column if not exists is_trial boolean not null default false;

-- 2) Eligibility for the app to decide whether to show the trial.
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

  return jsonb_build_object('eligible', true, 'reason', 'ok', 'max_seconds', 10);
end;
$$;

-- 3) Start the trial: all checks, then the user/device record, then the session.
create or replace function public.bitcall_start_trial_call(p_destination text, p_call_ref uuid, p_device_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_status jsonb;
begin
  if v_uid is null then raise exception 'not authenticated'; end if;
  if p_call_ref is null or coalesce(btrim(p_destination), '') = '' then
    raise exception 'destination and call reference required';
  end if;

  v_status := public.bitcall_trial_status(p_device_id);
  if not (v_status->>'eligible')::boolean then
    raise exception 'trial not available: %', v_status->>'reason';
  end if;

  if exists (select 1 from public.bitcall_call_sessions s where s.user_id = v_uid and s.settled = false) then
    raise exception 'another call is still active';
  end if;

  -- Race-safe record: a concurrent second attempt fails on the unique keys.
  insert into public.bitcall_trials (user_id, device_id, call_ref, destination)
  values (v_uid, btrim(p_device_id), p_call_ref, p_destination);

  insert into public.bitcall_call_sessions
    (call_ref, user_id, destination, rate_per_min, attempt_no, no_answer_fee, is_trial)
  values
    (p_call_ref, v_uid, p_destination, 0, 0, 0, true);

  return jsonb_build_object('ok', true, 'trial', true, 'max_seconds', 10,
                            'rate_per_min', 0, 'no_answer_fee', 0, 'attempt_no', 0);
exception
  when unique_violation then
    raise exception 'trial already used';
end;
$$;

-- 4) Answer: trial calls get the fixed 10-second limit, no balance check.
create or replace function public.bitcall_answer_call(p_call_ref uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  s public.bitcall_call_sessions%rowtype;
  v_balance numeric;
  v_max integer;
begin
  if v_uid is null then raise exception 'not authenticated'; end if;

  select * into s from public.bitcall_call_sessions
   where call_ref = p_call_ref and user_id = v_uid
   for update;
  if not found then raise exception 'call session not found'; end if;
  if s.settled then raise exception 'call already settled'; end if;

  if s.answered_at is not null then
    update public.bitcall_call_sessions set last_seen_at = now() where call_ref = p_call_ref;
    return jsonb_build_object('ok', true, 'trial', s.is_trial, 'rate_per_min', s.rate_per_min,
                              'max_seconds', s.max_seconds);
  end if;

  if s.is_trial then
    update public.bitcall_call_sessions
       set answered_at = now(), last_seen_at = now(), max_seconds = 10
     where call_ref = p_call_ref;
    return jsonb_build_object('ok', true, 'trial', true, 'rate_per_min', 0, 'max_seconds', 10);
  end if;

  select coalesce(w.balance, 0) into v_balance
    from public.wallets w where w.user_id = v_uid;
  v_balance := coalesce(v_balance, 0);

  v_max := floor(v_balance / (s.rate_per_min / 60.0))::integer;
  if v_max < 6 then
    raise exception 'insufficient balance';
  end if;

  update public.bitcall_call_sessions
     set answered_at = now(), last_seen_at = now(), max_seconds = v_max
   where call_ref = p_call_ref;

  return jsonb_build_object('ok', true, 'trial', false, 'rate_per_min', s.rate_per_min,
                            'max_seconds', v_max);
end;
$$;

-- 5) Finalize: trial sessions never charge. Other rules unchanged from v4.
create or replace function public._bitcall_finalize(p_call_ref uuid, p_end timestamptz)
returns numeric
language plpgsql
security definer
set search_path = ''
as $$
declare
  s public.bitcall_call_sessions%rowtype;
  v_balance numeric;
  v_billed_sec integer;
  v_cost numeric;
  v_charge numeric := 0;
  v_new numeric;
begin
  select * into s from public.bitcall_call_sessions
   where call_ref = p_call_ref
   for update;
  if not found then raise exception 'call session not found'; end if;

  insert into public.wallets(user_id) values (s.user_id) on conflict (user_id) do nothing;
  select coalesce(w.balance, 0) into v_balance
    from public.wallets w where w.user_id = s.user_id for update;

  if s.settled then
    return v_balance;
  end if;

  -- Free trial: closes at 0.00 USDT, answered or not.
  if s.is_trial then
    update public.bitcall_call_sessions
       set ended_at = p_end, settled = true, billed_usdt = 0
     where call_ref = p_call_ref;
    return v_balance;
  end if;

  if s.answered_at is null then
    v_charge := least(coalesce(s.no_answer_fee, 0), v_balance);
    v_new := round(v_balance - v_charge, 6);

    if v_charge > 0 then
      update public.wallets set balance = v_new, updated_at = now() where user_id = s.user_id;
      insert into public.wallet_transactions(
        user_id, transaction_type, direction, amount, balance_after, currency,
        reference_type, reference_id, description
      ) values (
        s.user_id, 'call_no_answer_fee', 'debit', v_charge, v_new, 'USDT',
        'voice_call', p_call_ref,
        'رسم عدم الرد إلى ' || s.destination || ' (المحاولة ' || coalesce(s.attempt_no, 1)::text || ' اليوم)'
      );
    else
      v_new := v_balance;
    end if;

    update public.bitcall_call_sessions
       set ended_at = p_end, settled = true, billed_usdt = v_charge
     where call_ref = p_call_ref;

    return v_new;
  end if;

  v_billed_sec := least(
    greatest(ceil(extract(epoch from (p_end - s.answered_at)))::integer, 6),
    s.max_seconds
  );
  v_cost := round(v_billed_sec * s.rate_per_min / 60.0, 4);

  v_charge := least(v_cost, v_balance);
  v_new := round(v_balance - v_charge, 6);

  update public.wallets
     set balance = v_new, updated_at = now()
   where user_id = s.user_id;

  if v_charge > 0 then
    insert into public.wallet_transactions(
      user_id, transaction_type, direction, amount, balance_after, currency,
      reference_type, reference_id, description
    ) values (
      s.user_id, 'voice_call', 'debit', v_charge, v_new, 'USDT',
      'voice_call', p_call_ref,
      'مكالمة دولية إلى ' || s.destination || ' (' || v_billed_sec::text || ' ثانية)'
    );
  end if;

  update public.bitcall_call_sessions
     set ended_at = p_end, settled = true, billed_usdt = v_charge
   where call_ref = p_call_ref;

  return v_new;
end;
$$;

-- 6) Permissions
revoke all on table public.bitcall_trials from public, anon, authenticated;
revoke all on function public.bitcall_trial_status(text)                  from public, anon;
revoke all on function public.bitcall_start_trial_call(text, uuid, text)  from public, anon;
grant execute on function public.bitcall_trial_status(text)               to authenticated;
grant execute on function public.bitcall_start_trial_call(text, uuid, text) to authenticated;

commit;
