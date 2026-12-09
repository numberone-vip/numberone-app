-- 1. Set unified 50% profit margin across all app services (with 0.25 USDT min profit floor)
UPDATE public.app_pricing_config
SET esim_profit_percent = 50.0,
    esim_min_profit_usdt = 0.25,
    hlr_profit_percent = 50.0,
    hlr_min_profit_usdt = 0.25,
    telnyx_number_profit_percent = 50.0,
    telnyx_number_min_profit_usdt = 0.25,
    fivesim_profit_percent = 50.0,
    fivesim_min_profit_usdt = 0.25,
    telnyx_call_profit_percent = 50.0,
    telnyx_call_min_profit_usdt = 0.25,
    transfer_fee_usdt = 0.25,
    updated_at = now()
WHERE singleton = true;

-- 2. Add hard CHECK (balance >= 0) constraint on wallets if no negative balances exist
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.wallets WHERE balance < 0) THEN
    IF NOT EXISTS (
      SELECT 1 FROM pg_constraint
      WHERE conrelid = 'public.wallets'::regclass AND conname = 'wallets_balance_non_negative'
    ) THEN
      ALTER TABLE public.wallets
        ADD CONSTRAINT wallets_balance_non_negative CHECK (balance >= 0);
    END IF;
  END IF;
END $$;

-- 3. Harden public.bitcall_begin_order against non-positive amounts (p_amount <= 0)
DO $$
DECLARE
  v_def text;
  v_new_def text;
BEGIN
  SELECT pg_get_functiondef(p.oid)
  INTO v_def
  FROM pg_proc p
  JOIN pg_namespace n ON n.oid = p.pronamespace
  WHERE n.nspname = 'public' AND p.proname = 'bitcall_begin_order'
  LIMIT 1;

  IF v_def IS NOT NULL AND position('p_amount <= 0' in v_def) = 0 THEN
    v_new_def := replace(
      v_def,
      'BEGIN',
      E'BEGIN\n  IF p_amount IS NULL OR p_amount <= 0 THEN\n    RAISE EXCEPTION \'INVALID_AMOUNT\';\n  END IF;'
    );
    EXECUTE v_new_def;
  END IF;
END $$;
