-- fix_bitcall_wallet_ledger_proxy_prices_cron
-- 1) bitcall_begin_order / bitcall_refund_order: write transaction_type, balance_after and uuid reference_id
--    to wallet_transactions (same as static_proxy_reserve_wallet / static_proxy_refund_order). Refund is idempotent.
-- 2) proxy_seller_prices: no access for anon/authenticated (server functions only).
-- 3) proxy-seller-sync-daily cron: clean net.http_post call with Vault secret and timeout.
-- Already applied on the live project on 2026-12-10.

CREATE OR REPLACE FUNCTION public.bitcall_begin_order(p_user_id uuid, p_kind text, p_request_key uuid, p_product_ref text, p_amount numeric, p_description text)
 RETURNS TABLE(o_order_id uuid, o_created boolean, o_status text, o_provider_order_id text, o_result jsonb, o_created_at timestamp with time zone)
 LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
AS $function$
declare
  v_row public.bitcall_service_orders%rowtype;
  v_balance numeric;
begin
  if p_amount is null or p_amount <= 0 then raise exception 'INVALID_AMOUNT'; end if;

  insert into public.bitcall_service_orders (user_id, kind, request_key, product_ref, amount, status)
  values (p_user_id, p_kind, p_request_key, p_product_ref, p_amount, 'debited')
  on conflict (user_id, kind, request_key) do nothing
  returning * into v_row;

  if v_row.id is null then
    select * into v_row from public.bitcall_service_orders
     where user_id = p_user_id and kind = p_kind and request_key = p_request_key;
    return query select v_row.id, false, v_row.status, v_row.provider_order_id, v_row.result, v_row.created_at;
    return;
  end if;

  select w.balance into v_balance from public.wallets w where w.user_id = p_user_id for update;
  if v_balance is null or v_balance < p_amount then
    raise exception 'INSUFFICIENT_BALANCE';
  end if;

  update public.wallets set balance = balance - p_amount, updated_at = now()
   where user_id = p_user_id
  returning balance into v_balance;

  insert into public.wallet_transactions
    (user_id, transaction_type, direction, amount, balance_after, reference_type, reference_id, description)
  values
    (p_user_id, 'purchase', 'debit', p_amount, v_balance, 'bitcall_' || p_kind, v_row.id, p_description);

  return query select v_row.id, true, v_row.status, v_row.provider_order_id, v_row.result, v_row.created_at;
end;
$function$;

CREATE OR REPLACE FUNCTION public.bitcall_refund_order(p_order_id uuid, p_reason text)
 RETURNS boolean
 LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
AS $function$
declare
  v public.bitcall_service_orders%rowtype;
  v_bal numeric;
begin
  select * into v from public.bitcall_service_orders where id = p_order_id for update;
  if not found then return false; end if;
  if v.status not in ('debited', 'provisioning', 'unknown', 'failed') then return false; end if;

  -- Refund only if a debit exists and no refund was recorded yet (idempotent).
  if exists (select 1 from public.wallet_transactions
              where reference_id = p_order_id and direction = 'debit' and reference_type like 'bitcall_%')
     and not exists (select 1 from public.wallet_transactions
              where reference_id = p_order_id and direction = 'credit' and reference_type = 'bitcall_refund') then
    update public.wallets set balance = balance + v.amount, updated_at = now()
     where user_id = v.user_id
    returning balance into v_bal;
    if v_bal is null then raise exception 'WALLET_NOT_FOUND'; end if;

    insert into public.wallet_transactions
      (user_id, transaction_type, direction, amount, balance_after, reference_type, reference_id, description)
    values
      (v.user_id, 'refund', 'credit', v.amount, v_bal, 'bitcall_refund', v.id,
       'Refund: ' || coalesce(p_reason, 'service unavailable'));
  end if;

  update public.bitcall_service_orders set status = 'refunded', updated_at = now() where id = p_order_id;
  return true;
end;
$function$;

REVOKE ALL ON FUNCTION public.bitcall_begin_order(uuid,text,uuid,text,numeric,text) FROM public, anon, authenticated;
REVOKE ALL ON FUNCTION public.bitcall_refund_order(uuid,text) FROM public, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.bitcall_begin_order(uuid,text,uuid,text,numeric,text) TO service_role;
GRANT EXECUTE ON FUNCTION public.bitcall_refund_order(uuid,text) TO service_role;

REVOKE ALL ON public.proxy_seller_prices FROM anon, authenticated;
GRANT ALL ON public.proxy_seller_prices TO service_role;

SELECT cron.alter_job(
  job_id := (select jobid from cron.job where jobname = 'proxy-seller-sync-daily'),
  schedule := '0 3 * * *',
  command := $cmd$
  select net.http_post(
    url := 'https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/proxy-seller-service',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-sync-secret', (select decrypted_secret from vault.decrypted_secrets where name = 'proxy_sync_secret' limit 1)
    ),
    body := jsonb_build_object('action', 'sync_reference'),
    timeout_milliseconds := 30000
  );
  $cmd$,
  active := true
);
