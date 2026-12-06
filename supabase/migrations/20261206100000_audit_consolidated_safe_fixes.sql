-- Number One: consolidated safe follow-up after the full audit (issue #67).
-- Idempotent: every statement can run again without changing an already-correct database.
-- Does NOT touch any table data. Safe to run against production after review.

-- 1) Close the legacy v1 deposit-request function. Clients now use
--    wallet_create_deposit_request_v2; the old function creates requests up to 100000
--    but never moves funds, so it is dead surface area.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public' AND p.proname = 'wallet_create_deposit_request'
  ) THEN
    REVOKE ALL ON FUNCTION public.wallet_create_deposit_request(numeric) FROM public, anon, authenticated;
  END IF;
END $$;

-- 2) Make sure the audit-flagged missing column exists. The committed migration
--    20261205120000_virtual_numbers_latest_activation_filter.sql filters on is_hidden,
--    so a rebuilt environment would fail without it.
ALTER TABLE private.virtual_number_activations
  ADD COLUMN IF NOT EXISTS is_hidden boolean NOT NULL DEFAULT false;

-- 3) Re-apply the pending admin functions as CREATE OR REPLACE so the file is
--    idempotent and can be applied to live even if a previous version exists.

-- 3a) Admin wallet adjustment + admin id list (from 20261121120000_admin_wallet_adjust.sql).
CREATE OR REPLACE FUNCTION public.admin_adjust_wallet_balance(
  p_user_id uuid, p_amount numeric, p_note text, p_request_id uuid
) RETURNS numeric
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE v_balance numeric; v_new numeric; v_prev_result numeric;
BEGIN
  IF NOT private.is_admin() THEN RAISE EXCEPTION 'not authorized'; END IF;
  IF p_request_id IS NULL THEN RAISE EXCEPTION 'request id required'; END IF;
  IF p_amount IS NULL OR p_amount = 0 OR abs(p_amount) > 1000000 THEN RAISE EXCEPTION 'invalid amount'; END IF;
  IF coalesce(pg_catalog.btrim(p_note), '') = '' THEN RAISE EXCEPTION 'audit note required'; END IF;

  INSERT INTO public.wallets(user_id) VALUES (p_user_id) ON CONFLICT (user_id) DO NOTHING;
  -- Row lock first: concurrent calls for the same wallet are serialized, so the duplicate check below is race-safe.
  SELECT w.balance INTO v_balance FROM public.wallets w WHERE w.user_id = p_user_id FOR UPDATE;

  SELECT t.balance_after INTO v_prev_result
  FROM public.wallet_transactions t
  WHERE t.user_id = p_user_id AND t.reference_type = 'admin_adjustment' AND t.reference_id = p_request_id
  LIMIT 1;
  IF FOUND THEN RETURN v_prev_result; END IF;  -- same request already applied: no second change

  v_new := pg_catalog.round(v_balance + p_amount, 8);
  IF v_new < 0 THEN RAISE EXCEPTION 'Insufficient wallet balance'; END IF;

  UPDATE public.wallets SET balance = v_new, updated_at = now() WHERE user_id = p_user_id;
  INSERT INTO public.wallet_transactions(
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, description
  ) VALUES (
    p_user_id, 'admin_adjustment', CASE WHEN p_amount > 0 THEN 'credit' ELSE 'debit' END,
    abs(p_amount), v_new, 'USDT', 'admin_adjustment', p_request_id,
    pg_catalog.btrim(p_note) || ' | previous balance: ' || v_balance::text || ' | new balance: ' || v_new::text
  );
  RETURN v_new;
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_list_admin_ids()
RETURNS TABLE(user_id uuid)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  IF NOT private.is_admin() THEN RAISE EXCEPTION 'not authorized'; END IF;
  RETURN QUERY SELECT a.user_id FROM public.admin_users a;
END;
$$;

-- 3b) Admin ledger (from 20261122100000_admin_wallet_ledger.sql).
CREATE OR REPLACE FUNCTION public.admin_list_wallet_transactions(p_limit integer DEFAULT 100)
RETURNS TABLE(
  id text, user_id text, transaction_type text, direction text, amount numeric,
  balance_after numeric, currency text, reference_type text, reference_id text,
  transaction_hash text, description text, created_at text
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $$
#variable_conflict use_column
BEGIN
  IF NOT private.is_admin() THEN RAISE EXCEPTION 'not authorized'; END IF;
  RETURN QUERY
    SELECT t.id::text, t.user_id::text, t.transaction_type::text, t.direction::text, t.amount,
           t.balance_after, t.currency::text, t.reference_type::text, t.reference_id::text,
           t.transaction_hash::text, t.description::text, t.created_at::text
    FROM public.wallet_transactions t
    ORDER BY t.created_at DESC
    LIMIT greatest(1, least(coalesce(p_limit, 100), 500));
END;
$$;

-- 3c) Admin subscription access reset (from 20261122120000_admin_reset_subscription_access.sql).
CREATE OR REPLACE FUNCTION public.admin_reset_subscription_access(
  p_subscription_id uuid,
  p_access_code text DEFAULT NULL,
  p_expiry_date date DEFAULT NULL
) RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE v_hash text;
BEGIN
  IF NOT private.is_admin() THEN RAISE EXCEPTION 'Not authorized'; END IF;
  IF p_subscription_id IS NULL THEN RAISE EXCEPTION 'Subscription id is required'; END IF;
  IF p_access_code IS NULL AND p_expiry_date IS NULL THEN RAISE EXCEPTION 'Nothing to update'; END IF;

  IF p_access_code IS NOT NULL THEN
    IF length(pg_catalog.btrim(p_access_code)) NOT BETWEEN 8 AND 256 THEN
      RAISE EXCEPTION 'Access code must be between 8 and 256 characters';
    END IF;
    v_hash := encode(
      extensions.digest(convert_to(pg_catalog.btrim(p_access_code), 'UTF8'), 'sha256'),
      'hex'
    );
  END IF;

  IF p_expiry_date IS NOT NULL AND p_expiry_date < current_date THEN
    RAISE EXCEPTION 'Expiry date cannot be in the past';
  END IF;

  UPDATE public.subscriptions
     SET access_code_hash = coalesce(v_hash, access_code_hash),
         expiry_date = coalesce(p_expiry_date, expiry_date)
   WHERE id = p_subscription_id;

  RETURN found;
END;
$$;

-- 4) Execution grants. Same policy as the source migrations: admin functions are
--    authenticated-only with the admin check inside the function; the legacy
--    deposit function stays closed for everyone.
REVOKE ALL ON FUNCTION public.admin_adjust_wallet_balance(uuid, numeric, text, uuid) FROM public, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_adjust_wallet_balance(uuid, numeric, text, uuid) TO authenticated;

REVOKE ALL ON FUNCTION public.admin_list_admin_ids() FROM public, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_list_admin_ids() TO authenticated;

REVOKE ALL ON FUNCTION public.admin_list_wallet_transactions(integer) FROM public, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_list_wallet_transactions(integer) TO authenticated;

REVOKE ALL ON FUNCTION public.admin_reset_subscription_access(uuid, text, date) FROM public, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_reset_subscription_access(uuid, text, date) TO authenticated;

DO $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public' AND p.proname = 'wallet_create_deposit_request'
  ) THEN
    REVOKE ALL ON FUNCTION public.wallet_create_deposit_request(numeric) FROM public, anon, authenticated;
  END IF;
END $$;
