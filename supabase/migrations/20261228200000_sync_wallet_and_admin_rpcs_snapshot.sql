-- Reference snapshot documenting live wallet & admin RPC signatures (2026-12-28).
-- Keeps local repository aligned with production without altering live grants.

CREATE OR REPLACE FUNCTION public.wallet_submit_deposit_tx(p_request_id uuid, p_transaction_hash text)
 RETURNS boolean
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  v_user_id uuid := auth.uid();
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;
  if p_transaction_hash is null or pg_catalog.btrim(p_transaction_hash) !~* '^[0-9a-f]{64}$' then
    raise exception 'Invalid transaction hash';
  end if;

  update public.wallet_deposit_requests
  set transaction_hash = lower(pg_catalog.btrim(p_transaction_hash)),
      status = 'submitted',
      submitted_at = pg_catalog.now()
  where id = p_request_id
    and user_id = v_user_id
    and payment_method = 'USDT_BEP20'
    and network = 'BEP20'
    and status = 'pending'
    and transaction_hash is null
    and created_at > pg_catalog.now() - interval '2 hours';

  if not found then
    raise exception 'Deposit request not found, expired, or already submitted';
  end if;
  return true;
exception
  when unique_violation then
    raise exception 'This transaction hash has already been submitted';
end;
$function$;
