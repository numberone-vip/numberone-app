-- 1. Add hard CHECK (balance >= 0) constraint on wallets if no negative balances exist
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

-- 2. Harden public.bitcall_begin_order against non-positive amounts (p_amount <= 0)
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
