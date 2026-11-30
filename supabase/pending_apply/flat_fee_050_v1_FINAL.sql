-- ============================================================================
-- Number One — flat 0.50 USDT deposit fee for every deposit method (v1).
-- FINAL FOR REVIEW. Apply manually after reconciling migrations.
--
-- Owner decisions applied:
--   * Binance USDT BEP20: credit = verified amount - 0.50 USDT. No rounding down to whole USDT.
--   * Sham Cash USD: 0.50 USDT fee (unchanged in value; now also enforced on the automatic path).
--   * Sham Cash SYP: 0.50 USDT fee after conversion at the live rate (new). Also enforced on the automatic path.
--
-- Replay protection is unchanged: status checks, transaction-hash and Binance-id uniqueness.
-- ============================================================================

begin;

-- 1) Binance USDT BEP20: flat fee, no whole-unit rounding.
create or replace function public.wallet_apply_verified_deposit(
  p_request_id uuid,
  p_transaction_hash text,
  p_verified_amount numeric,
  p_binance_deposit_id text default null
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_request public.wallet_deposit_requests%rowtype;
  v_balance numeric(20,8);
  v_new_balance numeric(20,8);
  v_credit_amount numeric(20,8);
begin
  if coalesce((auth.jwt() ->> 'role'), '') <> 'service_role' then
    raise exception 'Service role required';
  end if;
  if p_verified_amount is null or p_verified_amount <= 0 then
    raise exception 'Invalid verified amount';
  end if;
  if p_transaction_hash is null or p_transaction_hash !~* '^[0-9a-f]{64}$' then
    raise exception 'Invalid transaction hash';
  end if;
  if p_binance_deposit_id is null or btrim(p_binance_deposit_id) = '' then
    raise exception 'Missing Binance deposit identifier';
  end if;

  select * into v_request from public.wallet_deposit_requests
   where id = p_request_id for update;
  if not found then raise exception 'Deposit request not found'; end if;

  if v_request.status = 'credited' then
    return false;
  end if;

  if v_request.status <> 'submitted'
     or lower(v_request.transaction_hash) <> lower(p_transaction_hash) then
    raise exception 'Deposit request is not eligible for credit';
  end if;

  if v_request.currency <> 'USDT'
     or v_request.network <> 'BEP20'
     or round(p_verified_amount, 8) <> round(v_request.requested_amount, 8) then
    raise exception 'Verified deposit does not match requested amount, asset, or network';
  end if;

  v_credit_amount := round(p_verified_amount - 0.50, 8);
  if v_credit_amount <= 0 then
    raise exception 'Deposit does not cover the 0.50 USDT fee';
  end if;

  insert into public.wallets(user_id) values (v_request.user_id)
  on conflict (user_id) do nothing;

  select balance into v_balance from public.wallets
   where user_id = v_request.user_id for update;

  v_new_balance := v_balance + v_credit_amount;

  update public.wallets
     set balance = v_new_balance, updated_at = now()
   where user_id = v_request.user_id;

  insert into public.wallet_transactions(
    user_id, transaction_type, direction, amount, balance_after,
    reference_type, reference_id, transaction_hash, description
  ) values (
    v_request.user_id, 'deposit', 'credit', v_credit_amount,
    v_new_balance, 'deposit_request', v_request.id,
    lower(p_transaction_hash), 'Verified USDT BEP20 deposit (0.50 USDT fee deducted)'
  );

  update public.wallet_deposit_requests
     set status = 'credited',
         verified_amount = round(p_verified_amount, 8),
         binance_deposit_id = p_binance_deposit_id,
         credited_at = now()
   where id = v_request.id;

  return true;
exception
  when unique_violation then
    raise exception 'This blockchain transaction or Binance deposit has already been credited';
end;
$$;

-- 2) Sham Cash automatic path: flat 0.50 USDT fee for USD and SYP.
--    The caller passes the gross USDT amount; the fee is deducted here, in one place.
drop function if exists private.sham_auto_credit(uuid, numeric);

create or replace function private.sham_auto_credit(p_request_id uuid, p_credit numeric)
returns numeric
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_request public.wallet_deposit_requests%rowtype;
  v_balance numeric(20,8);
  v_new_balance numeric(20,8);
  v_source_currency text;
  v_net_credit numeric(20,8);
begin
  select d.* into v_request from public.wallet_deposit_requests d
   where d.id = p_request_id for update;

  if not found
     or v_request.payment_method not in ('SHAM_CASH_SYP','SHAM_CASH_USD')
     or v_request.status not in ('pending','submitted')
     or v_request.paid_amount is null
     or v_request.paid_amount <= 0 then
    raise exception 'Sham Cash request is not eligible for auto-credit';
  end if;

  if p_credit is null or p_credit <= 0.50 then
    raise exception 'Credit does not cover the 0.50 USDT fee';
  end if;

  v_source_currency := case when v_request.payment_method = 'SHAM_CASH_SYP' then 'SYP' else 'USD' end;
  v_net_credit := round(p_credit - 0.50, 8);

  insert into public.wallets (user_id) values (v_request.user_id)
  on conflict (user_id) do nothing;

  select w.balance into v_balance from public.wallets w
   where w.user_id = v_request.user_id for update;
  if v_balance is null then raise exception 'User wallet could not be locked'; end if;

  v_new_balance := (v_balance + v_net_credit)::numeric(20,8);

  update public.wallets
     set balance = v_new_balance, updated_at = now()
   where user_id = v_request.user_id;

  insert into public.wallet_transactions (
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, transaction_hash, description
  ) values (
    v_request.user_id, 'deposit', 'credit', v_net_credit, v_new_balance, 'USDT',
    'sham_cash_topup', v_request.id, null,
    format('Sham Cash %s top-up (auto-matched): paid %s %s; credited %s USDT (0.50 fee deducted)',
           v_source_currency, v_request.paid_amount, v_source_currency, v_net_credit)
  );

  update public.wallet_deposit_requests
     set status = 'credited', verified_amount = v_net_credit,
         credited_at = now(), reviewed_at = now(), rejection_reason = null,
         admin_note = 'auto-matched by reference and amount (0.50 fee deducted)'
   where id = v_request.id;

  return v_new_balance;
end;
$$;

revoke all on function private.sham_auto_credit(uuid, numeric) from public, anon, authenticated;

-- 3) Sham Cash automatic matcher: refuse amounts that cannot cover the fee with a normal reply.
--    A raised exception would make the webhook answer 500, the sender would retry, and the
--    retries would loop because the whole call rolls back. This guard returns a normal result instead.
do $$
declare
  d text;
  anchor text := 'v_outcome := case when v_usd > 50 then ''held'' else ''credited'' end;';
  guard text := 'if v_usd <= 0.50 then return jsonb_build_object(''matched'', false, ''reason'', ''amount_too_small''); end if; ' || anchor;
begin
  select pg_get_functiondef(p.oid) into d
    from pg_proc p join pg_namespace n on n.oid = p.pronamespace
   where n.nspname = 'public' and p.proname = 'sham_auto_match_and_approve';
  if d is null then raise exception 'sham_auto_match_and_approve not found'; end if;
  if (length(d) - length(replace(d, anchor, ''))) / length(anchor) <> 1 then
    raise exception 'anchor must occur exactly once';
  end if;
  execute replace(d, anchor, guard);
end $$;

commit;
