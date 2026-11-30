-- ============================================================================
-- Number One — Escalating no-answer fee per destination per day (v4).
-- FINAL FOR REVIEW. Incremental on top of v3 (already applied). Apply manually.
--
-- Rules (day = calendar date in Asia/Damascus, 00:00 to 23:59):
--   * Count unanswered attempts to the same number on the same day, per user.
--   * Attempt 1: 0.00 USDT. Attempt 2: 0.05. Attempt 3: 0.10. Attempt 4: 0.15.
--     Attempt 5: 0.20. Attempt 6 and above: 0.25 (cap).
--   * The fee is decided when the call starts and returned to the app before ringing.
--   * Charged only if the call goes unanswered. Answered calls pay the normal rate only.
--   * Charge never exceeds the balance (no debt).
--   * Answered attempts are not counted, so they do not raise the next fee.
-- ============================================================================

begin;

alter table public.bitcall_call_sessions
  add column if not exists no_answer_fee numeric(12,4),
  add column if not exists attempt_no integer;

-- Digits only, leading 00 removed: the same key the rate lookup uses.
create or replace function public._bitcall_digits(p_text text)
returns text
language sql
immutable
set search_path = ''
as $$
  select regexp_replace(regexp_replace(coalesce(p_text, ''), '[^0-9]', '', 'g'), '^00', '');
$$;

-- Fee for the n-th unanswered attempt of the day.
create or replace function public._bitcall_attempt_fee(p_attempt integer)
returns numeric
language sql
immutable
set search_path = ''
as $$
  select case
    when p_attempt <= 1 then 0.00
    when p_attempt = 2 then 0.05
    when p_attempt = 3 then 0.10
    when p_attempt = 4 then 0.15
    when p_attempt = 5 then 0.20
    else 0.25
  end::numeric;
$$;

-- Finalize: unanswered calls pay their attempt fee (capped by balance); answered calls pay the rate.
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

  if s.answered_at is null then
    -- Unanswered: charge this attempt's fee, never more than the balance.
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

-- Start: stale cleanup, balance checks, then the attempt number and fee for this call.
create or replace function public.bitcall_start_call(p_destination text, p_call_ref uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  r record;
  v_rate numeric;
  v_balance numeric;
  v_min_needed numeric;
  v_digits text;
  v_prior integer;
  v_attempt integer;
  v_fee numeric;
begin
  if v_uid is null then raise exception 'not authenticated'; end if;
  if p_call_ref is null or coalesce(btrim(p_destination), '') = '' then
    raise exception 'destination and call reference required';
  end if;

  for r in
    select s.call_ref, s.answered_at, s.last_seen_at
      from public.bitcall_call_sessions s
     where s.user_id = v_uid
       and s.settled = false
       and (
            (s.answered_at is null and s.started_at < now() - interval '5 minutes')
         or (s.answered_at is not null
             and coalesce(s.last_seen_at, s.answered_at) < now() - interval '2 minutes')
       )
  loop
    perform public._bitcall_finalize(
      r.call_ref,
      case when r.answered_at is null then now()
           else coalesce(r.last_seen_at, r.answered_at) end
    );
  end loop;

  if exists (
    select 1 from public.bitcall_call_sessions s
     where s.user_id = v_uid and s.settled = false
  ) then
    raise exception 'another call is still active';
  end if;

  v_rate := public.bitcall_rate_for(p_destination);

  select coalesce(w.balance, 0) into v_balance
    from public.wallets w where w.user_id = v_uid;
  v_balance := coalesce(v_balance, 0);

  v_min_needed := greatest(0.05, round(v_rate / 60.0 * 10, 6));
  if v_balance < v_min_needed then
    raise exception 'insufficient balance';
  end if;

  -- Unanswered attempts to this number today (Damascus day), excluding this call.
  v_digits := public._bitcall_digits(p_destination);
  select count(*)::integer into v_prior
    from public.bitcall_call_sessions s
   where s.user_id = v_uid
     and s.answered_at is null
     and s.call_ref <> p_call_ref
     and public._bitcall_digits(s.destination) = v_digits
     and (s.started_at at time zone 'Asia/Damascus')::date
         = (now() at time zone 'Asia/Damascus')::date;

  v_attempt := v_prior + 1;
  v_fee := public._bitcall_attempt_fee(v_attempt);

  insert into public.bitcall_call_sessions (call_ref, user_id, destination, rate_per_min, attempt_no, no_answer_fee)
  values (p_call_ref, v_uid, p_destination, v_rate, v_attempt, v_fee)
  on conflict (call_ref) do nothing;

  if not exists (
    select 1 from public.bitcall_call_sessions s
     where s.call_ref = p_call_ref and s.user_id = v_uid
  ) then
    raise exception 'call reference already used';
  end if;

  return jsonb_build_object(
    'ok', true,
    'rate_per_min', v_rate,
    'max_seconds', floor(v_balance / (v_rate / 60.0))::integer,
    'attempt_no', v_attempt,
    'no_answer_fee', v_fee
  );
end;
$$;

revoke all on function public._bitcall_digits(text)    from public, anon, authenticated;
revoke all on function public._bitcall_attempt_fee(integer) from public, anon, authenticated;

commit;
