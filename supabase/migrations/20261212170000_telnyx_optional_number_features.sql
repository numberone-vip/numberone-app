-- 1. Add optional per-number add-on columns (all OFF and $0 by default)
ALTER TABLE public.telnyx_numbers
  ADD COLUMN IF NOT EXISTS call_forwarding_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS call_forwarding_target text,
  ADD COLUMN IF NOT EXISTS voicemail_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS cnam_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS cnam_text text;

-- 2. Add configurable monthly prices for optional add-ons (cost + 50% markup)
INSERT INTO public.app_pricing_config (key, value_num, description)
VALUES
  ('telnyx_addon_forwarding_monthly_usdt', 0.30, 'Monthly price for optional Call Forwarding ($0.20 Telnyx MRC + 50%)'),
  ('telnyx_addon_voicemail_monthly_usdt', 0.50, 'Monthly price for optional Smart Voicemail'),
  ('telnyx_addon_cnam_monthly_usdt', 0.60, 'Monthly price for optional Caller ID Name CNAM ($0.40 Telnyx MRC + 50%)')
ON CONFLICT (key) DO NOTHING;

-- 3. Secure RPC to charge and toggle optional number features on demand
CREATE OR REPLACE FUNCTION public.user_toggle_telnyx_feature(
  p_number_id uuid,
  p_feature text,
  p_enabled boolean,
  p_value text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, private
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_num record;
  v_price numeric(12,2) := 0;
  v_already boolean := false;
  v_bal numeric(12,2);
  v_key text;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  SELECT * INTO v_num
  FROM public.telnyx_numbers
  WHERE id = p_number_id AND user_id = v_uid
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'Number not found or access denied';
  END IF;

  IF p_feature = 'forwarding' THEN
    v_already := v_num.call_forwarding_enabled;
    v_key := 'telnyx_addon_forwarding_monthly_usdt';
  ELSIF p_feature = 'voicemail' THEN
    v_already := v_num.voicemail_enabled;
    v_key := 'telnyx_addon_voicemail_monthly_usdt';
  ELSIF p_feature = 'cnam' THEN
    v_already := v_num.cnam_enabled;
    v_key := 'telnyx_addon_cnam_monthly_usdt';
  ELSE
    RAISE EXCEPTION 'Invalid feature';
  END IF;

  -- Charge monthly add-on fee ONLY when enabling a currently disabled feature
  IF p_enabled AND NOT v_already THEN
    SELECT COALESCE(value_num, 0.50) INTO v_price
    FROM public.app_pricing_config WHERE key = v_key;

    SELECT balance INTO v_bal
    FROM public.wallets WHERE user_id = v_uid FOR UPDATE;

    IF COALESCE(v_bal, 0) < v_price THEN
      RAISE EXCEPTION 'Insufficient wallet balance (%.2f USDT required)', v_price;
    END IF;

    UPDATE public.wallets
    SET balance = balance - v_price, updated_at = now()
    WHERE user_id = v_uid;

    INSERT INTO public.wallet_transactions (user_id, type, amount, status, description)
    VALUES (
      v_uid,
      'purchase',
      -v_price,
      'completed',
      format('تفعيل ميزة اختيارية (%s) للرقم %s', p_feature, v_num.phone_number)
    );
  END IF;

  IF p_feature = 'forwarding' THEN
    UPDATE public.telnyx_numbers
    SET call_forwarding_enabled = p_enabled,
        call_forwarding_target = CASE WHEN p_enabled THEN NULLIF(trim(p_value), '') ELSE NULL END
    WHERE id = p_number_id;
  ELSIF p_feature = 'voicemail' THEN
    UPDATE public.telnyx_numbers
    SET voicemail_enabled = p_enabled
    WHERE id = p_number_id;
  ELSIF p_feature = 'cnam' THEN
    UPDATE public.telnyx_numbers
    SET cnam_enabled = p_enabled,
        cnam_text = CASE WHEN p_enabled THEN NULLIF(trim(p_value), '') ELSE NULL END
    WHERE id = p_number_id;
  END IF;

  RETURN jsonb_build_object(
    'ok', true,
    'charged_usdt', CASE WHEN p_enabled AND NOT v_already THEN v_price ELSE 0 END
  );
END;
$$;

REVOKE EXECUTE ON FUNCTION public.user_toggle_telnyx_feature(uuid, text, boolean, text) FROM anon, PUBLIC;
GRANT EXECUTE ON FUNCTION public.user_toggle_telnyx_feature(uuid, text, boolean, text) TO authenticated;
