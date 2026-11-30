-- ============================================================================
-- Number One — Bitcall server-side billing (v3, FINAL)
-- Replaces v2 (v2 was never applied). Apply manually in Supabase SQL Editor,
-- ONLY after the migration history is reconciled with the live database.
--
-- Rules:
--   * Rates: public.bitcall_rates (edit from the dashboard, no app update).
--   * Unanswered call: 0.00 USDT, no ledger entry.
--   * Answered call: server fixes max_seconds = floor(balance / rate_per_sec).
--   * Billing never exceeds the balance (immediate cut-off, no debt).
--   * Start needs >= 0.05 USDT AND >= 10 seconds of talk at the destination rate.
--   * Stale sessions are finalized automatically, so a closed app never blocks a user:
--       - unanswered and older than 5 minutes  -> closed at 0.00 USDT
--       - answered, no heartbeat for 2 minutes -> closed at the last heartbeat
--   * Every timestamp comes from the server clock (now()).
--   * Settlement is idempotent per call and only for the caller's own sessions.
--
-- App flow:
--   1) bitcall_start_call(destination, call_ref)   before dialing
--   2) bitcall_answer_call(call_ref)               when the callee answers
--   3) bitcall_heartbeat(call_ref)                 every 30 s while connected
--   4) bitcall_settle_call(call_ref)               when the call ends
-- ============================================================================

begin;

-- ---------------------------------------------------------------------------
-- 1) Rates
-- ---------------------------------------------------------------------------
create table if not exists public.bitcall_rates (
  prefix        text primary key,
  rate_per_min  numeric(12,4) not null check (rate_per_min > 0),
  label         text not null,
  updated_at    timestamptz not null default now()
);

insert into public.bitcall_rates (prefix, rate_per_min, label) values
  ('963', 0.70, 'Syria'),
  ('1',   0.05, 'USA / Canada'),
  ('44',  0.05, 'United Kingdom'),
  ('49',  0.05, 'Germany'),
  ('31',  0.05, 'Netherlands'),
  ('30',  0.05, 'Greece'),
  ('32',  0.05, 'Belgium'),
  ('33',  0.05, 'France'),
  ('34',  0.05, 'Spain'),
  ('36',  0.05, 'Hungary'),
  ('39',  0.05, 'Italy'),
  ('40',  0.05, 'Romania'),
  ('41',  0.05, 'Switzerland'),
  ('43',  0.05, 'Austria'),
  ('45',  0.05, 'Denmark'),
  ('46',  0.05, 'Sweden'),
  ('47',  0.05, 'Norway'),
  ('48',  0.05, 'Poland'),
  ('351', 0.05, 'Portugal'),
  ('352', 0.05, 'Luxembourg'),
  ('353', 0.05, 'Ireland'),
  ('354', 0.05, 'Iceland'),
  ('356', 0.05, 'Malta'),
  ('357', 0.05, 'Cyprus'),
  ('358', 0.05, 'Finland'),
  ('359', 0.05, 'Bulgaria'),
  ('370', 0.05, 'Lithuania'),
  ('371', 0.05, 'Latvia'),
  ('372', 0.05, 'Estonia'),
  ('385', 0.05, 'Croatia'),
  ('386', 0.05, 'Slovenia'),
  ('420', 0.05, 'Czech Republic'),
  ('421', 0.05, 'Slovakia'),
  ('423', 0.05, 'Liechtenstein'),
  ('',    0.12, 'Rest of world (default)')
on conflict (prefix) do nothing;

alter table public.bitcall_rates enable row level security;
-- No policies on purpose: only SECURITY DEFINER functions read it.

-- ---------------------------------------------------------------------------
-- 2) Sessions
-- ---------------------------------------------------------------------------
create table if not exists public.bitcall_call_sessions (
  call_ref       uuid primary key,
  user_id        uuid not null references auth.users(id) on delete cascade,
  destination    text not null,
  rate_per_min   numeric(12,4),
  started_at     timestamptz not null default now(),
  answered_at    timestamptz,
  last_seen_at   timestamptz,
  max_seconds    integer,
  ended_at       timestamptz,
  settled        boolean not null default false,
  billed_usdt    numeric(12,6)
);
create index if not exists bitcall_call_sessions_user_open_idx
  on public.bitcall_call_sessions(user_id) where settled = false;

alter table public.bitcall_call_sessions enable row level security;
-- No policies on purpose.

-- ---------------------------------------------------------------------------
-- 3) Rate lookup (internal). Longest matching prefix on digits only.
-- ---------------------------------------------------------------------------
create or replace function public.bitcall_rate_for(p_destination text)
returns numeric
language plpgsql
stable
set search_path = ''
as $$
declare
  v_digits text;
  v_rate numeric;
begin
  v_digits := regexp_replace(coalesce(p_destination, ''), '[^0-9]', '', 'g');
  v_digits := regexp_replace(v_digits, '^00', '');

  select r.rate_per_min into v_rate
    from public.bitcall_rates r
   where r.prefix = '' or v_digits like r.prefix || '%'
   order by length(r.prefix) desc
   limit 1;

  if v_rate is null then
    raise exception 'no rate configured';
  end if;
  return v_rate;
end;
$$;

-- Public quote for display only. Not a billing decision.
create or replace function public.bitcall_quote(p_destination text)
returns numeric
language sql
stable
security definer
set search_path = ''
as $$
  select public.bitcall_rate_for(p_destination);
$$;

-- ---------------------------------------------------------------------------
-- 4) Finalize (internal). Charges a session up to p_end, idempotent.
-- ---------------------------------------------------------------------------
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

  -- Never answered: nothing to charge.
  if s.answered_at is null then
    update public.bitcall_call_sessions
       set ended_at = p_end, settled = true, billed_usdt = 0
     where call_ref = p_call_ref;
    return v_balance;
  end if;

  -- Talk time from the server clock. Minimum 6 seconds, capped at the limit.
  v_billed_sec := least(
    greatest(ceil(extract(epoch from (p_end - s.answered_at)))::integer, 6),
    s.max_seconds
  );
  v_cost := round(v_billed_sec * s.rate_per_min / 60.0, 4);

  -- Immediate cut-off: never charge more than the balance.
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

-- ---------------------------------------------------------------------------
-- 5) Start: finalizes stale sessions, checks balance, records the session.
-- ---------------------------------------------------------------------------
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
begin
  if v_uid is null then raise exception 'not authenticated'; end if;
  if p_call_ref is null or coalesce(btrim(p_destination), '') = '' then
    raise exception 'destination and call reference required';
  end if;

  -- Close stale sessions of this user first.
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

  -- Any session still open is a live call: one at a time.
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

  insert into public.bitcall_call_sessions (call_ref, user_id, destination, rate_per_min)
  values (p_call_ref, v_uid, p_destination, v_rate)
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
    'max_seconds', floor(v_balance / (v_rate / 60.0))::integer
  );
end;
$$;

-- ---------------------------------------------------------------------------
-- 6) Answer: fixes the talk-time limit at the moment of answer.
-- ---------------------------------------------------------------------------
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
    return jsonb_build_object('ok', true, 'rate_per_min', s.rate_per_min,
                              'max_seconds', s.max_seconds);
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

  return jsonb_build_object('ok', true, 'rate_per_min', s.rate_per_min,
                            'max_seconds', v_max);
end;
$$;

-- ---------------------------------------------------------------------------
-- 7) Heartbeat: proves the answered call is still alive.
-- ---------------------------------------------------------------------------
create or replace function public.bitcall_heartbeat(p_call_ref uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then raise exception 'not authenticated'; end if;

  update public.bitcall_call_sessions
     set last_seen_at = now()
   where call_ref = p_call_ref
     and user_id = v_uid
     and settled = false
     and answered_at is not null;
  return found;
end;
$$;

-- ---------------------------------------------------------------------------
-- 8) Settle: the caller ends the call. Idempotent.
-- ---------------------------------------------------------------------------
create or replace function public.bitcall_settle_call(p_call_ref uuid)
returns numeric
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then raise exception 'not authenticated'; end if;

  if not exists (
    select 1 from public.bitcall_call_sessions s
     where s.call_ref = p_call_ref and s.user_id = v_uid
  ) then
    raise exception 'call session not found';
  end if;

  return public._bitcall_finalize(p_call_ref, now());
end;
$$;

-- ---------------------------------------------------------------------------
-- 9) Permissions: signed-in users only. Internal helpers are not exposed.
-- ---------------------------------------------------------------------------
revoke all on function public.bitcall_rate_for(text)               from public, anon, authenticated;
revoke all on function public._bitcall_finalize(uuid, timestamptz) from public, anon, authenticated;

revoke all on function public.bitcall_quote(text)                  from public, anon;
revoke all on function public.bitcall_start_call(text, uuid)       from public, anon;
revoke all on function public.bitcall_answer_call(uuid)            from public, anon;
revoke all on function public.bitcall_heartbeat(uuid)              from public, anon;
revoke all on function public.bitcall_settle_call(uuid)            from public, anon;

grant execute on function public.bitcall_quote(text)               to authenticated;
grant execute on function public.bitcall_start_call(text, uuid)    to authenticated;
grant execute on function public.bitcall_answer_call(uuid)         to authenticated;
grant execute on function public.bitcall_heartbeat(uuid)           to authenticated;
grant execute on function public.bitcall_settle_call(uuid)         to authenticated;

-- ---------------------------------------------------------------------------
-- 10) Retire the client-trusted RPC. Run ONLY after the new app is installed
--     on all devices.
-- ---------------------------------------------------------------------------
-- revoke execute on function public.charge_bitcall_call(text, integer, numeric, uuid) from authenticated;

commit;
