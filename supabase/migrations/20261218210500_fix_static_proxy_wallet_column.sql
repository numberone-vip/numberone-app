CREATE OR REPLACE FUNCTION public.debit_wallet(p_user uuid, p_amount numeric)
RETURNS numeric
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $$
DECLARE
  new_balance numeric;
BEGIN
  IF p_amount IS NULL OR p_amount <= 0 THEN
    RAISE EXCEPTION 'INVALID_AMOUNT' USING errcode = 'P0003';
  END IF;

  UPDATE public.wallets
     SET balance = pg_catalog.round(balance - p_amount, 8),
         updated_at = now()
   WHERE user_id = p_user
     AND balance >= p_amount
  RETURNING balance INTO new_balance;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'INSUFFICIENT_BALANCE' USING errcode = 'P0001';
  END IF;

  RETURN new_balance;
END;
$$;

CREATE OR REPLACE FUNCTION public.credit_wallet(p_user uuid, p_amount numeric)
RETURNS numeric
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $$
DECLARE
  new_balance numeric;
BEGIN
  IF p_amount IS NULL OR p_amount <= 0 THEN
    RAISE EXCEPTION 'INVALID_AMOUNT' USING errcode = 'P0003';
  END IF;

  UPDATE public.wallets
     SET balance = pg_catalog.round(balance + p_amount, 8),
         updated_at = now()
   WHERE user_id = p_user
  RETURNING balance INTO new_balance;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'WALLET_NOT_FOUND' USING errcode = 'P0002';
  END IF;

  RETURN new_balance;
END;
$$;
