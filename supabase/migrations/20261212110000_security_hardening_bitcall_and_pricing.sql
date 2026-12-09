-- 1. Harden privileges on public.bitcall_service_orders (defense-in-depth)
REVOKE ALL ON TABLE public.bitcall_service_orders FROM anon, authenticated;
GRANT SELECT ON TABLE public.bitcall_service_orders TO authenticated;

ALTER TABLE public.bitcall_service_orders ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "users_read_own_bitcall_orders" ON public.bitcall_service_orders;
CREATE POLICY "users_read_own_bitcall_orders"
  ON public.bitcall_service_orders
  FOR SELECT
  TO authenticated
  USING (auth.uid() = user_id);

-- 2. Deduplicate repeated v_fee lookup in public.transfer_wallet_balance
DO $$
DECLARE
  v_def text;
  v_clean text;
  v_target text := E'SELECT COALESCE(transfer_fee_usdt, 0.25) INTO v_fee FROM public.app_pricing_config WHERE singleton = true;';
BEGIN
  SELECT pg_get_functiondef(p.oid)
  INTO v_def
  FROM pg_proc p
  JOIN pg_namespace n ON n.oid = p.pronamespace
  WHERE n.nspname = 'public' AND p.proname = 'transfer_wallet_balance'
  LIMIT 1;

  IF v_def IS NOT NULL AND position(v_target in v_def) > 0 THEN
    -- Keep only the first occurrence right after BEGIN
    v_clean := replace(v_def, v_target, '');
    v_clean := replace(v_clean, 'BEGIN', E'BEGIN\n  ' || v_target);
    EXECUTE v_clean;
  END IF;
END $$;
