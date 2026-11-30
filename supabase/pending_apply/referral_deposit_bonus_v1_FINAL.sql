-- ============================================================================
-- Number One — Referral double bonus on first qualifying deposit (v1).
-- FINAL FOR REVIEW. Apply manually after reconciling migrations.
--
-- Rule: when the referred user's FIRST qualifying deposit is credited
--       (net credit >= 5.00 USDT), BOTH the referrer and the referred user
--       receive 0.50 USDT, once, immediately.
--
-- Safety:
--   * Idempotent: referral_bonus_claims is keyed by referred_user_id. A user can
--     trigger the bonus once, ever, even under concurrent deposits.
--   * No self-referral: referrer and referred user must differ.
--   * The referred account must have a confirmed email.
--   * Bonus credits go through wallets and wallet_transactions, like every other money move.
--   * Hooked on wallet_transactions (type 'deposit'), so every deposit path is covered:
--     Binance USDT, Sham Cash automatic, and Sham Cash manual approval.
--
-- The old order-percentage referral trigger is not attached to any table, and no
-- settings row exists, so it never pays. Nothing in it is changed here.
-- ============================================================================

begin;

-- 1) Idempotency and audit record: one row per referred user, ever.
create table if not exists public.referral_bonus_claims (
  referred_user_id    uuid primary key references auth.users(id) on delete cascade,
  referrer_user_id    uuid not null references auth.users(id) on delete cascade,
  source_transaction  text not null,
  deposit_usdt        numeric(20,8) not null,
  bonus_usdt          numeric(12,2) not null check (bonus_usdt > 0),
  granted_at          timestamptz not null default now(),
  check (referrer_user_id <> referred_user_id)
);

alter table public.referral_bonus_claims enable row level security;
-- No policies on purpose: read through get_my_referral_stats() only.

-- 2) Trigger logic. Constants are the program rules.
create or replace function private.referral_on_deposit()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  c_min_deposit constant numeric := 5.00;
  c_bonus       constant numeric := 0.50;
  v_referrer    uuid;
  v_confirmed   boolean;
  v_bal_ref     numeric;
  v_bal_new     numeric;
begin
  -- Only real credits to a wallet, never the bonuses themselves.
  if new.direction <> 'credit' or new.transaction_type <> 'deposit' then
    return new;
  end if;
  if new.amount is null or new.amount < c_min_deposit then
    return new;
  end if;

  select ur.referred_by into v_referrer
    from public.user_referrals ur where ur.user_id = new.user_id;
  if v_referrer is null or v_referrer = new.user_id then
    return new;
  end if;

  select (u.email_confirmed_at is not null) into v_confirmed
    from auth.users u where u.id = new.user_id;
  if not coalesce(v_confirmed, false) then
    return new;
  end if;

  -- Claim first. A second qualifying deposit by the same user finds the row and stops here.
  insert into public.referral_bonus_claims
    (referred_user_id, referrer_user_id, source_transaction, deposit_usdt, bonus_usdt)
  values
    (new.user_id, v_referrer, new.id::text, new.amount, c_bonus)
  on conflict (referred_user_id) do nothing;
  if not found then
    return new;
  end if;

  -- Credit the referrer, then the referred user. Lock in a fixed order to avoid deadlocks.
  insert into public.wallets (user_id) values (v_referrer) on conflict (user_id) do nothing;
  insert into public.wallets (user_id) values (new.user_id) on conflict (user_id) do nothing;

  select w.balance into v_bal_ref from public.wallets w where w.user_id = v_referrer for update;
  v_bal_new := round(v_bal_ref + c_bonus, 8);
  update public.wallets set balance = v_bal_new, updated_at = now() where user_id = v_referrer;
  insert into public.wallet_transactions (
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, description
  ) values (
    v_referrer, 'referral_bonus', 'credit', c_bonus, v_bal_new, 'USDT',
    'referral_bonus', null,
    'Referral bonus: a friend you invited made their first qualifying deposit'
  );

  select w.balance into v_bal_ref from public.wallets w where w.user_id = new.user_id for update;
  v_bal_new := round(v_bal_ref + c_bonus, 8);
  update public.wallets set balance = v_bal_new, updated_at = now() where user_id = new.user_id;
  insert into public.wallet_transactions (
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, description
  ) values (
    new.user_id, 'referral_bonus', 'credit', c_bonus, v_bal_new, 'USDT',
    'referral_bonus', null,
    'Welcome bonus: your first qualifying deposit was credited with a referral bonus'
  );

  return new;
end;
$$;

drop trigger if exists referral_on_deposit_trg on public.wallet_transactions;
create trigger referral_on_deposit_trg
  after insert on public.wallet_transactions
  for each row execute function private.referral_on_deposit();

-- 3) Stats for the app: invited, activated (their first qualifying deposit happened), total earned.
create or replace function public.get_my_referral_stats()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_invited integer;
  v_activated integer;
  v_earned numeric;
begin
  if v_uid is null then raise exception 'not authenticated'; end if;

  select count(*)::integer into v_invited
    from public.user_referrals ur where ur.referred_by = v_uid;

  select count(*)::integer into v_activated
    from public.referral_bonus_claims c where c.referrer_user_id = v_uid;

  select coalesce(sum(c.bonus_usdt), 0) into v_earned
    from public.referral_bonus_claims c where c.referrer_user_id = v_uid;

  -- Bonus received as a referred user (your own welcome bonus).
  select v_earned + coalesce(sum(c.bonus_usdt), 0) into v_earned
    from public.referral_bonus_claims c where c.referred_user_id = v_uid;

  return jsonb_build_object(
    'invited', v_invited,
    'activated', v_activated,
    'total_earned', v_earned
  );
end;
$$;

revoke all on function private.referral_on_deposit() from public, anon, authenticated;
revoke all on function public.get_my_referral_stats() from public, anon;
grant execute on function public.get_my_referral_stats() to authenticated;

commit;
