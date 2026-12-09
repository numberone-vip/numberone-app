-- Adds a small, server-only top-up for a Telnyx purchase reservation.
-- Used when the live Telnyx price rises slightly between the shown price and the order.
-- Debits only the difference, updates the reservation amount and writes a ledger row.
-- NOT applied yet: review, then apply with the Supabase migration tooling.

CREATE OR REPLACE FUNCTION public.service_telnyx_top_up_reservation(p_purchase uuid, p_extra numeric)
RETURNS numeric
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_user uuid;
  v_state text;
  v_bal numeric(20,8);
  v_new numeric(20,8);
BEGIN
  IF p_purchase IS NULL OR p_extra IS NULL OR p_extra <= 0 THEN
    RAISE EXCEPTION 'invalid top-up';
  END IF;

  SELECT user_id, state INTO v_user, v_state
  FROM public.telnyx_purchases WHERE id = p_purchase FOR UPDATE;
  IF NOT FOUND OR v_state <> 'processing' THEN
    RAISE EXCEPTION 'purchase is not in processing state';
  END IF;

  SELECT balance INTO v_bal FROM public.wallets WHERE user_id = v_user FOR UPDATE;
  IF v_bal IS NULL OR v_bal < p_extra THEN
    RAISE EXCEPTION 'insufficient balance';
  END IF;

  v_new := round(v_bal - p_extra, 8);
  UPDATE public.wallets SET balance = v_new, updated_at = now() WHERE user_id = v_user;
  UPDATE public.telnyx_purchases SET amount = amount + p_extra, updated_at = now() WHERE id = p_purchase;

  INSERT INTO public.wallet_transactions (
    user_id, transaction_type, direction, amount, balance_after, currency,
    reference_type, reference_id, description
  ) VALUES (
    v_user, 'purchase', 'debit', p_extra, v_new, 'USDT',
    'telnyx_purchase', p_purchase, 'Telnyx live price adjustment'
  );

  RETURN v_new;
END;
$function$;

REVOKE ALL ON FUNCTION public.service_telnyx_top_up_reservation(uuid, numeric) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.service_telnyx_top_up_reservation(uuid, numeric) TO service_role;
