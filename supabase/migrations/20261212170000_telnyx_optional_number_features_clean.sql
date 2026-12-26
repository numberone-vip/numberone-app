-- =========================================================================
-- Telnyx Optional Number Add-on Features (Clean & Hardened Version)
-- Compatible with:
--   - public.app_pricing_config (singleton = true pattern)
--   - public.wallet_transactions (ledger pattern)
--   - SECURITY DEFINER + SET search_path TO ''
-- Prerequisite: public.telnyx_numbers table must exist before running this.
-- =========================================================================

-- 1. Add configurable monthly prices for optional add-ons to singleton config
ALTER TABLE public.app_pricing_config
  ADD COLUMN IF NOT EXISTS telnyx_addon_forwarding_monthly_usdt numeric(12,4) NOT NULL DEFAULT 0.30,
  ADD COLUMN IF NOT EXISTS telnyx_addon_voicemail_monthly_usdt  numeric(12,4) NOT NULL DEFAULT 0.50,
  ADD COLUMN IF NOT EXISTS telnyx_addon_cnam_monthly_usdt       numeric(12,4) NOT NULL DEFAULT 0.60;

-- 2. Add optional per-number add-on columns (all OFF by default)
ALTER TABLE public.telnyx_numbers
  ADD COLUMN IF NOT EXISTS call_forwarding_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS call_forwarding_target  text,
  ADD COLUMN IF NOT EXISTS voicemail_enabled       boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS cnam_enabled            boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS cnam_text               text;

-- 3. Secure RPC to charge and toggle optional number features on demand
CREATE OR REPLACE FUNCTION public.user_toggle_telnyx_feature(
  p_number_id uuid,
  p_feature   text,
  p_enabled   boolean,
  p_value     text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $$
DECLARE
  v_uid      uuid := auth.uid();
  v_num      public.telnyx_numbers%ROWTYPE;
  v_cfg      public.app_pricing_config%ROWTYPE;
  v_price    numeric(20,8) := 0;
  v_already  boolean := false;
  v_bal      numeric(20,8);
  v_new_bal  numeric(20,8);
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

  SELECT * INTO v_cfg
  FROM public.app_pricing_config
  WHERE singleton = true;

  IF p_feature = 'forwarding' THEN
    v_already := v_num.call_forwarding_enabled;
    v_price   := COALESCE(v_cfg.telnyx_addon_forwarding_monthly_usdt, 0.30);
  ELSIF p_feature = 'voicemail' THEN
    v_already := v_num.voicemail_enabled;
    v_price   := COALESCE(v_cfg.telnyx_addon_voicemail_monthly_usdt, 0.50);
  ELSIF p_feature = 'cnam' THEN
    v_already := v_num.cnam_enabled;
    v_price   := COALESCE(v_cfg.telnyx_addon_cnam_monthly_usdt, 0.60);
  ELSE
    RAISE EXCEPTION 'Invalid feature: %', p_feature;
  END IF;

  -- Charge monthly add-on fee ONLY when enabling a currently disabled feature
  IF p_enabled AND NOT v_already AND v_price > 0 THEN
    SELECT balance INTO v_bal
    FROM public.wallets
    WHERE user_id = v_uid
    FOR UPDATE;

    IF v_bal IS NULL OR v_bal < v_price THEN
      RAISE EXCEPTION 'Insufficient wallet balance (%.2f USDT required)', v_price;
    END IF;

    v_new_bal := pg_catalog.round(v_bal - v_price, 8);

    UPDATE public.wallets
    SET balance = v_new_bal, updated_at = now()
    WHERE user_id = v_uid;

    INSERT INTO public.wallet_transactions (
      user_id, transaction_type, direction, amount, balance_after, currency,
      reference_type, reference_id, description
    ) VALUES (
      v_uid, 'purchase', 'debit', v_price, v_new_bal, 'USDT',
      'telnyx_addon', p_number_id,
      pg_catalog.format('تفعيل ميزة اختيارية (%s) للرقم %s', p_feature, v_num.phone_number)
    );
  END IF;

  IF p_feature = 'forwarding' THEN
    UPDATE public.telnyx_numbers
    SET call_forwarding_enabled = p_enabled,
        call_forwarding_target  = CASE WHEN p_enabled THEN NULLIF(pg_catalog.trim(p_value), '') ELSE NULL END,
        updated_at              = now()
    WHERE id = p_number_id;
  ELSIF p_feature = 'voicemail' THEN
    UPDATE public.telnyx_numbers
    SET voicemail_enabled = p_enabled,
        updated_at        = now()
    WHERE id = p_number_id;
  ELSIF p_feature = 'cnam' THEN
    UPDATE public.telnyx_numbers
    SET cnam_enabled = p_enabled,
        cnam_text    = CASE WHEN p_enabled THEN NULLIF(pg_catalog.trim(p_value), '') ELSE NULL END,
        updated_at   = now()
    WHERE id = p_number_id;
  END IF;

  RETURN pg_catalog.jsonb_build_object(
    'ok', true,
    'feature', p_feature,
    'enabled', p_enabled,
    'charged_usdt', CASE WHEN p_enabled AND NOT v_already THEN v_price ELSE 0 END
  );
END;
$$;

REVOKE ALL ON FUNCTION public.user_toggle_telnyx_feature(uuid, text, boolean, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.user_toggle_telnyx_feature(uuid, text, boolean, text) TO authenticated;
