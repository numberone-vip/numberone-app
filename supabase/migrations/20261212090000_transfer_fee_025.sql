-- Update central transfer fee to 0.25 USDT
UPDATE public.app_pricing_config
SET transfer_fee_usdt = 0.25, updated_at = now()
WHERE singleton = true AND transfer_fee_usdt = 0.10;
