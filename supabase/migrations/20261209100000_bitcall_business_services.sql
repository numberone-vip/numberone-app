-- ============================================================================
-- Bitcall business services: Travel eSIM and HLR number lookup.
--
-- Money rules enforced here (not in the app):
--   * The wallet is debited in the same transaction that creates the order row,
--     so a debit can never exist without an order and vice versa.
--   * request_key is unique per (user, kind): a double-tap or a retried request
--     returns the existing order and never debits twice.
--   * Refunds are idempotent: an order is refunded at most once.
--
-- ADAPT BEFORE RUNNING: the two blocks marked ADAPT assume a `wallets` table
-- (user_id, balance, updated_at) and a `wallet_transactions` table
-- (user_id, direction, amount, reference_type, reference_id, description).
-- Rename the columns to match the existing wallet schema in your project.
-- ============================================================================

create table if not exists public.bitcall_service_orders (
  id                 uuid primary key default gen_random_uuid(),
  user_id            uuid not null references auth.users(id) on delete cascade,
  kind               text not null check (kind in ('esim', 'hlr')),
  request_key        uuid not null,
  product_ref        text not null,
  amount             numeric(12, 4) not null check (amount >= 0),
  status             text not null default 'debited'
                     check (status in ('debited', 'provisioning', 'delivered',
                                       'completed', 'unknown', 'failed', 'refunded')),
  provider_order_id  text,
  -- Normalized, non-sensitive lookup result (HLR only). eSIM activation codes are
  -- never stored here: they are re-read from Bitcall on demand.
  result             jsonb,
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  unique (user_id, kind, request_key)
);

create index if not exists bitcall_service_orders_user_idx
  on public.bitcall_service_orders (user_id, created_at desc);

-- Clients never read or write this table directly; edge functions use the service role.
alter table public.bitcall_service_orders enable row level security;

-- ----------------------------------------------------------------------------
-- Begin an order: idempotent on (user, kind, request_key), debits the wallet
-- atomically. Raises INSUFFICIENT_BALANCE and rolls everything back if short.
-- ----------------------------------------------------------------------------
create or replace function public.bitcall_begin_order(
  p_user_id     uuid,
  p_kind        text,
  p_request_key uuid,
  p_product_ref text,
  p_amount      numeric,
  p_description text
)
returns table (
  o_order_id          uuid,
  o_created           boolean,
  o_status            text,
  o_provider_order_id text,
  o_result            jsonb,
  o_created_at        timestamptz
)
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row     public.bitcall_service_orders%rowtype;
  v_balance numeric;
begin
  insert into public.bitcall_service_orders (user_id, kind, request_key, product_ref, amount, status)
  values (p_user_id, p_kind, p_request_key, p_product_ref, p_amount, 'debited')
  on conflict (user_id, kind, request_key) do nothing
  returning * into v_row;

  if v_row.id is null then
    -- Replay of an earlier request: return the existing order, debit nothing.
    select * into v_row
      from public.bitcall_service_orders
     where user_id = p_user_id and kind = p_kind and request_key = p_request_key;
    return query select v_row.id, false, v_row.status, v_row.provider_order_id,
                        v_row.result, v_row.created_at;
    return;
  end if;

  -- ADAPT: wallet table and column names.
  select w.balance into v_balance from public.wallets w where w.user_id = p_user_id for update;
  if v_balance is null or v_balance < p_amount then
    raise exception 'INSUFFICIENT_BALANCE';
  end if;

  -- ADAPT: wallet table, column and ledger names.
  update public.wallets set balance = balance - p_amount, updated_at = now()
   where user_id = p_user_id;
  insert into public.wallet_transactions (user_id, direction, amount, reference_type, reference_id, description)
  values (p_user_id, 'debit', p_amount, 'bitcall_' || p_kind, v_row.id::text, p_description);

  return query select v_row.id, true, v_row.status, v_row.provider_order_id,
                      v_row.result, v_row.created_at;
end;
$$;

-- ----------------------------------------------------------------------------
-- Refund an order exactly once. Delivered or completed orders are never refunded
-- here: a delivered eSIM or a finished lookup has been provided.
-- ----------------------------------------------------------------------------
create or replace function public.bitcall_refund_order(p_order_id uuid, p_reason text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v public.bitcall_service_orders%rowtype;
begin
  select * into v from public.bitcall_service_orders where id = p_order_id for update;
  if not found then return false; end if;
  if v.status not in ('debited', 'provisioning', 'unknown', 'failed') then return false; end if;

  -- ADAPT: wallet table, column and ledger names.
  update public.wallets set balance = balance + v.amount, updated_at = now()
   where user_id = v.user_id;
  insert into public.wallet_transactions (user_id, direction, amount, reference_type, reference_id, description)
  values (v.user_id, 'credit', v.amount, 'bitcall_refund', v.id::text,
          'Refund: ' || coalesce(p_reason, 'service unavailable'));

  update public.bitcall_service_orders
     set status = 'refunded', updated_at = now()
   where id = p_order_id;
  return true;
end;
$$;

revoke all on function public.bitcall_begin_order(uuid, text, uuid, text, numeric, text) from public, anon, authenticated;
revoke all on function public.bitcall_refund_order(uuid, text) from public, anon, authenticated;
grant execute on function public.bitcall_begin_order(uuid, text, uuid, text, numeric, text) to service_role;
grant execute on function public.bitcall_refund_order(uuid, text) to service_role;
