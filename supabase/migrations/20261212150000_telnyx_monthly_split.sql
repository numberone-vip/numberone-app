-- Telnyx: agreed pricing formula, split into a recurring monthly part and a one-time setup part.
--
--   monthly_usdt          = sell(monthly_cost)                              (recurring, with margin)
--   upfront_usdt          = sell(max(0, upfront_cost - monthly_cost))       (one-time, with margin; 0 if none)
--   first bill            = upfront_usdt + monthly_usdt * months * (1 - discount%)   rounded UP to the cent
--   renewal (each month)  = monthly_usdt only
--   discount by months    = 1: 0%, 3: 10%, 6: 15%, 12: 20%
--
-- Problem fixed: complete_telnyx_purchase stored monthly_price = amount / months, where amount includes
-- the one-time setup fee, so renewals charged the setup fee again.
--
-- NOT applied to the live database. Review, then apply through the migration pipeline.

ALTER TABLE public.telnyx_purchases
  ADD COLUMN IF NOT EXISTS upfront_usdt numeric(20,6),
  ADD COLUMN IF NOT EXISTS monthly_usdt numeric(20,6);

-- Records the split for an open purchase, before the order is placed. Service role only.
-- Verifies that the reserved amount covers the formula (the amount may be higher, never lower).
CREATE OR REPLACE FUNCTION public.service_telnyx_set_purchase_split(
  p_purchase uuid, p_upfront numeric, p_monthly numeric, p_months integer, p_discount numeric
) RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_amount numeric(20,6);
  v_bill numeric;
  v_expected_discount numeric;
BEGIN
  IF coalesce(auth.jwt() ->> 'role', '') <> 'service_role' THEN
    RAISE EXCEPTION 'Service role required' USING ERRCODE = '42501';
  END IF;
  IF p_purchase IS NULL OR p_upfront IS NULL OR p_upfront < 0 OR p_monthly IS NULL OR p_monthly <= 0 THEN
    RAISE EXCEPTION 'invalid purchase split';
  END IF;

  v_expected_discount := CASE p_months WHEN 1 THEN 0 WHEN 3 THEN 10 WHEN 6 THEN 15 WHEN 12 THEN 20 ELSE NULL END;
  IF v_expected_discount IS NULL OR p_discount IS DISTINCT FROM v_expected_discount THEN
    RAISE EXCEPTION 'invalid months or discount';
  END IF;

  SELECT amount INTO v_amount FROM public.telnyx_purchases
   WHERE id = p_purchase AND state IN ('reserved', 'processing') FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'purchase not found or not open';
  END IF;

  v_bill := ceil((p_upfront + p_monthly * p_months * (1 - p_discount / 100)) * 100 - 0.000001) / 100;
  IF v_amount + 0.000001 < v_bill THEN
    RAISE EXCEPTION 'reserved amount is below the billed total';
  END IF;

  UPDATE public.telnyx_purchases
     SET upfront_usdt = round(p_upfront, 6),
         monthly_usdt = round(p_monthly, 6),
         months = p_months,
         discount_percent = p_discount,
         updated_at = now()
   WHERE id = p_purchase;
END;
$function$;

REVOKE ALL ON FUNCTION public.service_telnyx_set_purchase_split(uuid, numeric, numeric, integer, numeric) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.service_telnyx_set_purchase_split(uuid, numeric, numeric, integer, numeric) TO service_role;

-- complete_telnyx_purchase: the renewal price is the monthly part only.
-- Everything else is identical to the live function.
CREATE OR REPLACE FUNCTION public.complete_telnyx_purchase(
  p_purchase uuid, p_telnyx_number_id text, p_phone_number text, p_telnyx_order_id text,
  p_connection_id text DEFAULT NULL::text, p_country_code text DEFAULT NULL::text
) RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
declare
  v_purchase public.telnyx_purchases%rowtype;
  v_number public.telnyx_numbers%rowtype;
  v_sub_id uuid;
  v_billing_id uuid;
  v_tx_id uuid;
  v_now timestamptz := now();
  v_end timestamptz;
  v_months integer;
  v_markup numeric := 0;
  v_provider_cost numeric;
  v_monthly_price numeric;
begin
  if p_purchase is null or nullif(trim(p_telnyx_number_id),'') is null or nullif(trim(p_phone_number),'') is null or nullif(trim(p_telnyx_order_id),'') is null then
    raise exception 'missing_provider_confirmation_fields';
  end if;

  select * into v_purchase from public.telnyx_purchases where id = p_purchase for update;
  if not found then raise exception 'purchase_not_found'; end if;

  v_months := greatest(coalesce(v_purchase.months, 1), 1);
  v_end := v_now + make_interval(days => 30 * v_months);

  if v_purchase.state = 'succeeded' then
    select * into v_number from public.telnyx_numbers
     where telnyx_number_id = p_telnyx_number_id or metadata->>'purchase_id' = p_purchase::text limit 1;
    return jsonb_build_object(
      'ok', true, 'duplicate', true, 'purchase_id', p_purchase,
      'phone_number', coalesce(v_number.phone_number, v_purchase.phone_number),
      'telnyx_number_id', coalesce(v_number.telnyx_number_id, v_purchase.telnyx_number_id),
      'subscription_id', v_number.subscription_id
    );
  end if;

  if v_purchase.state not in ('reserved','processing','uncertain') then
    raise exception 'purchase_not_completable_state:%', v_purchase.state;
  end if;
  if v_purchase.telnyx_order_id is not null and v_purchase.telnyx_order_id <> p_telnyx_order_id then raise exception 'telnyx_order_id_mismatch'; end if;
  if v_purchase.phone_number is not null and v_purchase.phone_number <> p_phone_number then raise exception 'phone_number_mismatch'; end if;
  if v_purchase.telnyx_number_id is not null and v_purchase.telnyx_number_id <> p_telnyx_number_id then raise exception 'telnyx_number_id_mismatch'; end if;

  perform pg_advisory_xact_lock(hashtextextended('telnyx:' || p_purchase::text, 0));

  select * into v_number from public.telnyx_numbers
   where metadata->>'purchase_id' = p_purchase::text or telnyx_number_id = p_telnyx_number_id limit 1 for update;

  if found then
    if v_number.user_id <> v_purchase.user_id or v_number.phone_number <> p_phone_number
       or v_number.telnyx_number_id <> p_telnyx_number_id or v_number.metadata->>'purchase_id' <> p_purchase::text then
      raise exception 'number_already_linked_to_another_purchase';
    end if;
    v_sub_id := v_number.subscription_id;
  else
    select id into v_sub_id from public.subscriptions
     where user_id = v_purchase.user_id and phone_number = p_phone_number and status = 'active'
     order by created_at desc limit 1 for update;
    if v_sub_id is null then
      insert into public.subscriptions(user_id, phone_number, status, expiry_date, admin_note)
      values (v_purchase.user_id, p_phone_number, 'active', (v_end at time zone 'UTC')::date,
              'Telnyx purchase ' || p_purchase::text || ' / order ' || p_telnyx_order_id)
      returning id into v_sub_id;
    end if;

    select coalesce(markup_percent,0) into v_markup from public.telnyx_config where id = true;

    v_provider_cost := coalesce(
      v_purchase.provider_total,
      case when 1 + coalesce(v_markup,0)/100 > 0
           then round(v_purchase.amount / (1 + coalesce(v_markup,0)/100), 6)
           else v_purchase.amount end
    );

    -- Renewal price = monthly part only. Legacy fallback only when no split was recorded.
    v_monthly_price := coalesce(v_purchase.monthly_usdt, round(v_purchase.amount / v_months, 6));

    insert into public.telnyx_numbers(
      user_id, phone_number, telnyx_number_id, status, monthly_price, started_at, expires_at,
      auto_renew, subscription_id, voice_enabled, metadata
    ) values (
      v_purchase.user_id, p_phone_number, p_telnyx_number_id, 'active', v_monthly_price, v_now, v_end,
      false, v_sub_id, true,
      jsonb_strip_nulls(jsonb_build_object(
        'purchase_id', p_purchase::text,
        'telnyx_order_id', p_telnyx_order_id,
        'connection_id', p_connection_id,
        'provider_status', 'active',
        'provider_cost', v_provider_cost,
        'markup_percent', v_markup,
        'country_code', p_country_code,
        'months', v_months,
        'discount_percent', v_purchase.discount_percent,
        'upfront_usdt', v_purchase.upfront_usdt,
        'monthly_usdt', v_purchase.monthly_usdt
      ))
    ) returning * into v_number;
  end if;

  select id into v_tx_id from public.wallet_transactions
   where user_id = v_purchase.user_id and reference_type = 'telnyx_purchase' and reference_id = p_purchase
     and transaction_type = 'purchase' and direction = 'debit'
   order by created_at desc limit 1;

  insert into public.business_cloud_billing_records(
    user_id, subscription_id, billing_reference, amount, currency, period_start, period_end,
    status, payment_transaction_id, idempotency_key, description, settled_at
  ) values (
    v_purchase.user_id, v_sub_id, 'TELNYX-' || p_purchase::text, v_purchase.amount, 'USDT', v_now, v_end,
    'paid', v_tx_id, v_purchase.idempotency_key,
    'Telnyx number ' || p_phone_number || ' / order ' || p_telnyx_order_id || ' / ' || v_months || ' month(s)',
    v_now
  ) on conflict (idempotency_key) do update set
    subscription_id = excluded.subscription_id,
    status = 'paid',
    settled_at = coalesce(public.business_cloud_billing_records.settled_at, excluded.settled_at)
  returning id into v_billing_id;

  update public.telnyx_numbers set
    last_charge_id = v_billing_id,
    metadata = metadata || jsonb_strip_nulls(jsonb_build_object(
      'purchase_id', p_purchase::text, 'telnyx_order_id', p_telnyx_order_id,
      'connection_id', p_connection_id, 'provider_status', 'active')),
    updated_at = now()
  where id = v_number.id;

  update public.telnyx_purchases set
    state = 'succeeded', phone_number = p_phone_number, telnyx_number_id = p_telnyx_number_id,
    telnyx_order_id = p_telnyx_order_id, failure_detail = null, updated_at = now()
  where id = p_purchase;

  return jsonb_build_object(
    'ok', true, 'duplicate', false, 'purchase_id', p_purchase, 'phone_number', p_phone_number,
    'telnyx_number_id', p_telnyx_number_id, 'subscription_id', v_sub_id, 'billing_id', v_billing_id,
    'amount_charged', v_purchase.amount, 'expires_at', v_end, 'months', v_months,
    'discount_percent', v_purchase.discount_percent
  );
end;
$function$;
