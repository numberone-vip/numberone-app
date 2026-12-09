-- Secure RPC to manually extend an owned Telnyx number subscription by 1, 3, 6, or 12 months
CREATE OR REPLACE FUNCTION public.user_extend_telnyx_number(
  p_number_id uuid,
  p_months integer
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, private
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_num record;
  v_disc numeric := 0;
  v_monthly numeric(12,2);
  v_total numeric(12,2);
  v_bal numeric(12,2);
  v_base_ts timestamptz;
  v_new_exp timestamptz;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF p_months NOT IN (1, 3, 6, 12) THEN
    RAISE EXCEPTION 'Invalid extension period';
  END IF;

  SELECT * INTO v_num
  FROM public.telnyx_numbers
  WHERE id = p_number_id AND user_id = v_uid
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'Number not found or access denied';
  END IF;

  v_disc := CASE p_months
    WHEN 3 THEN 0.10
    WHEN 6 THEN 0.15
    WHEN 12 THEN 0.20
    ELSE 0.00
  END;

  v_monthly := GREATEST(COALESCE(v_num.monthly_price, 1.50), 0.50);
  v_total := CEIL((v_monthly * p_months * (1.0 - v_disc)) * 100.0) / 100.0;

  SELECT balance INTO v_bal
  FROM public.wallets WHERE user_id = v_uid FOR UPDATE;

  IF COALESCE(v_bal, 0) < v_total THEN
    RAISE EXCEPTION 'Insufficient wallet balance (%.2f USDT required)', v_total;
  END IF;

  UPDATE public.wallets
  SET balance = balance - v_total, updated_at = now()
  WHERE user_id = v_uid;

  v_base_ts := GREATEST(COALESCE(v_num.expires_at, now()), now());
  v_new_exp := v_base_ts + make_interval(days => p_months * 30);

  UPDATE public.telnyx_numbers
  SET expires_at = v_new_exp,
      status = 'active',
      updated_at = now()
  WHERE id = p_number_id;

  INSERT INTO public.wallet_transactions (user_id, type, amount, status, description)
  VALUES (
    v_uid,
    'purchase',
    -v_total,
    'completed',
    format('تمديد اشتراك الرقم %s لمدة %s شهر', v_num.phone_number, p_months)
  );

  RETURN jsonb_build_object(
    'ok', true,
    'charged_usdt', v_total,
    'new_expires_at', v_new_exp
  );
END;
$$;

REVOKE EXECUTE ON FUNCTION public.user_extend_telnyx_number(uuid, integer) FROM anon, PUBLIC;
GRANT EXECUTE ON FUNCTION public.user_extend_telnyx_number(uuid, integer) TO authenticated;
