-- ============================================================================
-- Number One — Peer-to-peer wallet transfer (v1). FINAL FOR REVIEW. Apply manually.
--
-- Rules:
--   * Recipient found by email or referral code. Self-transfer refused.
--   * Minimum transfer 1.00 USDT. Sender pays the transfer fee 0.10 USDT on top.
--   * Recipient receives exactly the amount.
--   * Only transferable funds: capped by the balance, by net deposits, and excluding
--     referral bonuses received. This is a conservative approximation (see notes).
--   * Idempotent per request_id: a retried request never moves money twice.
--   * Both sides are recorded in wallet_transactions. Locks are taken in a fixed order.
-- ============================================================================

begin;

create table if not exists public.wallet_transfers (
  id            uuid primary key default gen_random_uuid(),
  request_id    uuid not null unique,
  sender_id     uuid not null references auth.users(id) on delete cascade,
  recipient_id  uuid not null references auth.users(id) on delete cascade,
  amount        numeric(20,8) not null check (amount >= 1.00),
  fee           numeric(20,8) not null check (fee >= 0),
  created_at    timestamptz not null default now(),
  check (sender_id <> recipient_id)
);
alter table public.wallet_transfers enable row level security;
-- No policies on purpose: read through the function only.

create or replace function public.transfer_wallet_balance(
  p_recipient text,
  p_amount numeric,
  p_request_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  c_min constant numeric := 1.00;
  c_fee constant numeric := 0.10;
  v_sender uuid := auth.uid();
  v_recipient uuid;
  v_key text := lower(btrim(coalesce(p_recipient, '')));
  v_existing public.wallet_transfers%rowtype;
  v_confirmed boolean;
  v_balance_s numeric;
  v_balance_r numeric;
  v_deposits numeric;
  v_bonuses numeric;
  v_sent numeric;
  v_transferable numeric;
  v_total numeric;
  v_new_s numeric;
  v_new_r numeric;
begin
  if v_sender is null then raise exception 'not authenticated'; end if;
  if p_request_id is null then raise exception 'request id required'; end if;

  -- Idempotency: the same request returns the same result, never a second transfer.
  select * into v_existing from public.wallet_transfers where request_id = p_request_id;
  if found then
    if v_existing.sender_id <> v_sender then raise exception 'request id already used'; end if;
    return jsonb_build_object('ok', true, 'duplicate', true, 'transfer_id', v_existing.id);
  end if;

  if p_amount is null or p_amount < c_min then
    raise exception 'minimum transfer is 1.00 USDT';
  end if;
  if v_key = '' then raise exception 'recipient required'; end if;

  -- Resolve the recipient by email or referral code.
  select u.id into v_recipient from auth.users u where lower(u.email) = v_key limit 1;
  if v_recipient is null then
    select ur.user_id into v_recipient from public.user_referrals ur
     where ur.referral_code = upper(v_key) limit 1;
  end if;
  if v_recipient is null then raise exception 'recipient not found'; end if;
  if v_recipient = v_sender then raise exception 'you cannot transfer to yourself'; end if;

  select (u.email_confirmed_at is not null) into v_confirmed from auth.users u where u.id = v_sender;
  if not coalesce(v_confirmed, false) then raise exception 'confirm your email before transferring'; end if;

  -- Fixed lock order prevents deadlocks between two opposite transfers.
  insert into public.wallets(user_id) values (v_sender) on conflict (user_id) do nothing;
  insert into public.wallets(user_id) values (v_recipient) on conflict (user_id) do nothing;
  if v_sender < v_recipient then
    select balance into v_balance_s from public.wallets where user_id = v_sender for update;
    select balance into v_balance_r from public.wallets where user_id = v_recipient for update;
  else
    select balance into v_balance_r from public.wallets where user_id = v_recipient for update;
    select balance into v_balance_s from public.wallets where user_id = v_sender for update;
  end if;
  v_balance_s := coalesce(v_balance_s, 0);
  v_balance_r := coalesce(v_balance_r, 0);

  -- Transferable = min(balance, net deposits - sent) minus bonuses received.
  select coalesce(sum(amount), 0) into v_deposits from public.wallet_transactions
   where user_id = v_sender and transaction_type = 'deposit' and direction = 'credit';
  select coalesce(sum(amount), 0) into v_bonuses from public.wallet_transactions
   where user_id = v_sender and transaction_type = 'referral_bonus' and direction = 'credit';
  select coalesce(sum(amount), 0) into v_sent from public.wallet_transfers where sender_id = v_sender;

  v_transferable := least(v_balance_s, v_deposits - v_sent) - v_bonuses;
  v_total := p_amount + c_fee;
  if v_transferable < v_total then
    raise exception 'insufficient transferable balance (available %, needed %)',
      greatest(round(v_transferable, 2), 0), round(v_total, 2);
  end if;

  v_new_s := round(v_balance_s - v_total, 8);
  v_new_r := round(v_balance_r + p_amount, 8);

  update public.wallets set balance = v_new_s, updated_at = now() where user_id = v_sender;
  update public.wallets set balance = v_new_r, updated_at = now() where user_id = v_recipient;

  insert into public.wallet_transfers (request_id, sender_id, recipient_id, amount, fee)
  values (p_request_id, v_sender, v_recipient, p_amount, c_fee)
  returning * into v_existing;

  insert into public.wallet_transactions (
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, description
  ) values (
    v_sender, 'transfer_out', 'debit', v_total, v_new_s, 'USDT',
    'wallet_transfer', v_existing.id,
    'Transfer sent: ' || p_amount::text || ' USDT + ' || c_fee::text || ' USDT fee'
  );

  insert into public.wallet_transactions (
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, description
  ) values (
    v_recipient, 'transfer_in', 'credit', p_amount, v_new_r, 'USDT',
    'wallet_transfer', v_existing.id,
    'Transfer received: ' || p_amount::text || ' USDT'
  );

  return jsonb_build_object('ok', true, 'duplicate', false, 'transfer_id', v_existing.id,
                            'sent', p_amount, 'fee', c_fee, 'new_balance', v_new_s);
end;
$$;

revoke all on function public.transfer_wallet_balance(text, numeric, uuid) from public, anon;
grant execute on function public.transfer_wallet_balance(text, numeric, uuid) to authenticated;

commit;
