CREATE TABLE IF NOT EXISTS public.binance_deposit_credits (
  txid text PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  asset text NOT NULL,
  amount numeric(20, 8) NOT NULL CHECK (amount > 0),
  network text,
  credited_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.binance_deposit_credits ENABLE ROW LEVEL SECURITY;

CREATE POLICY "users_read_own_binance_deposits"
  ON public.binance_deposit_credits
  FOR SELECT
  TO authenticated
  USING (auth.uid() = user_id);

CREATE OR REPLACE FUNCTION public.credit_binance_deposit_once(
  p_user_id uuid,
  p_txid text,
  p_asset text,
  p_amount numeric,
  p_network text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $$
DECLARE
  v_balance numeric;
  v_new_balance numeric;
  v_existing record;
BEGIN
  IF p_user_id IS NULL OR p_txid IS NULL OR btrim(p_txid) = '' THEN
    RAISE EXCEPTION 'invalid_parameters';
  END IF;

  IF p_amount IS NULL OR p_amount <= 0 THEN
    RAISE EXCEPTION 'invalid_amount';
  END IF;

  SELECT user_id, asset, amount, credited_at
    INTO v_existing
    FROM public.binance_deposit_credits
   WHERE txid = btrim(p_txid);

  IF FOUND THEN
    IF v_existing.user_id <> p_user_id THEN
      RAISE EXCEPTION 'txid_already_claimed_by_another_user';
    END IF;
    RETURN jsonb_build_object(
      'status', 'already_credited',
      'txid', btrim(p_txid),
      'amount', v_existing.amount,
      'asset', v_existing.asset
    );
  END IF;

  INSERT INTO public.wallets (user_id)
  VALUES (p_user_id)
  ON CONFLICT (user_id) DO NOTHING;

  SELECT balance
    INTO v_balance
    FROM public.wallets
   WHERE user_id = p_user_id
   FOR UPDATE;

  v_new_balance := pg_catalog.round(COALESCE(v_balance, 0) + p_amount, 8);

  INSERT INTO public.binance_deposit_credits (txid, user_id, asset, amount, network)
  VALUES (btrim(p_txid), p_user_id, upper(btrim(p_asset)), p_amount, p_network);

  UPDATE public.wallets
     SET balance = v_new_balance,
         updated_at = now()
   WHERE user_id = p_user_id;

  INSERT INTO public.wallet_transactions (
    user_id,
    transaction_type,
    direction,
    amount,
    balance_after,
    currency,
    reference_type,
    reference_id,
    description
  )
  VALUES (
    p_user_id,
    'deposit',
    'credit',
    p_amount,
    v_new_balance,
    upper(btrim(p_asset)),
    'binance_txid',
    btrim(p_txid),
    'Binance deposit verified'
  );

  RETURN jsonb_build_object(
    'status', 'credited',
    'txid', btrim(p_txid),
    'amount', p_amount,
    'asset', upper(btrim(p_asset)),
    'balance_after', v_new_balance
  );
END;
$$;

REVOKE ALL ON FUNCTION public.credit_binance_deposit_once(uuid, text, text, numeric, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.credit_binance_deposit_once(uuid, text, text, numeric, text) TO service_role;
