DO $$
DECLARE
  v_def text;
  v_new_def text;
BEGIN
  SELECT pg_get_functiondef(p.oid)
  INTO v_def
  FROM pg_proc p
  JOIN pg_namespace n ON n.oid = p.pronamespace
  WHERE n.nspname = 'public' AND p.proname = 'transfer_wallet_balance'
  LIMIT 1;

  IF v_def IS NULL THEN
    RAISE EXCEPTION 'transfer_wallet_balance not found';
  END IF;

  v_new_def := replace(v_def, 'c_fee CONSTANT numeric := 0.20;', 'v_fee numeric := 0.25;');
  v_new_def := replace(v_new_def, 'c_fee', 'v_fee');
  v_new_def := replace(
    v_new_def,
    'BEGIN',
    E'BEGIN\n  SELECT COALESCE(transfer_fee_usdt, 0.25) INTO v_fee FROM public.app_pricing_config WHERE singleton = true;'
  );

  EXECUTE v_new_def;
END $$;
