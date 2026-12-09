-- Telegram admin notifications for Bitcall service orders (eSIM and HLR).
--
-- Same delivery path as the existing app-error alert (private.notify_admin_telegram_on_app_error_log):
-- net.http_post to the notify-admin-telegram edge function, authenticated with the
-- 'telegram_webhook_secret' stored in Vault. The call is wrapped so a Telegram outage
-- never blocks or rolls back a purchase or a refund.
--
-- Events:
--   1. success  : order status becomes 'delivered' (eSIM) or 'completed' (HLR)
--   2. failure  : order is refunded (status 'refunded'); normal failure, no urgent flag
--   3. urgent   : provider-side failure (balance, API, timeout, unavailable) or outcome
--                 unknown ('unknown'), sent with type BITCALL_URGENT
--
-- NOT applied to the live database. Review, then apply through the migration pipeline.
-- Requires: pg_net, supabase_vault (already present in this project).
-- The notify-admin-telegram function must accept types BITCALL_ORDER and BITCALL_URGENT
-- and send body.text to the admin chat. Its source is not in this migration.

CREATE OR REPLACE FUNCTION private.notify_admin_telegram_bitcall_order()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_url constant text := 'https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/notify-admin-telegram';
  v_secret text;
  v_service text;
  v_outcome text;
  v_reason text := '';
  v_email text;
  v_urgent boolean := false;
  v_type text;
  v_title text;
  v_text text;
BEGIN
  IF new.status IS NOT DISTINCT FROM old.status THEN
    RETURN new;
  END IF;
  IF new.status NOT IN ('delivered', 'completed', 'refunded', 'unknown') THEN
    RETURN new;
  END IF;

  BEGIN
    SELECT decrypted_secret INTO v_secret
    FROM vault.decrypted_secrets WHERE name = 'telegram_webhook_secret' LIMIT 1;
    IF coalesce(v_secret, '') = '' THEN
      RAISE WARNING 'Telegram webhook secret is missing from Vault';
      RETURN new;
    END IF;

    v_service := CASE new.kind
      WHEN 'esim' THEN 'شريحة سفر eSIM'
      WHEN 'hlr' THEN 'فحص رقم HLR'
      ELSE new.kind
    END;

    -- Refund reason is written by bitcall_refund_order as 'Refund: <reason>'.
    SELECT wt.description INTO v_reason
    FROM public.wallet_transactions wt
    WHERE wt.reference_type = 'bitcall_refund' AND wt.reference_id = new.id::text
    ORDER BY wt.created_at DESC
    LIMIT 1;
    v_reason := coalesce(v_reason, '');

    SELECT u.email INTO v_email FROM auth.users u WHERE u.id = new.user_id;

    IF new.status IN ('delivered', 'completed') THEN
      v_type := 'BITCALL_ORDER';
      v_outcome := 'نجاح ✅';
      v_title := 'طلب Bitcall ناجح';
    ELSIF new.status = 'refunded' THEN
      v_type := 'BITCALL_ORDER';
      v_outcome := 'فشل وتم الاسترداد ❌';
      v_title := 'فشل طلب Bitcall';
      -- Provider-side causes need immediate attention (funds, API, timeout, product availability).
      IF v_reason ~* '(PROVIDER|INSUFFICIENT|FUNDS|TIMEOUT|UNAUTH|UNAVAILABLE|API|5[0-9][0-9])' THEN
        v_urgent := true;
      END IF;
    ELSE
      -- 'unknown': the provider outcome could not be confirmed.
      v_urgent := true;
      v_type := 'BITCALL_URGENT';
      v_outcome := 'نتيجة غير مؤكدة من المزوّد ⚠️';
      v_title := 'تنبيه عاجل: طلب Bitcall بنتيجة غير مؤكدة';
    END IF;

    IF v_urgent THEN
      v_type := 'BITCALL_URGENT';
      v_title := '🚨 تنبيه عاجل: ' || v_title;
    END IF;

    v_text := v_title || E'\n'
      || 'الخدمة: ' || v_service || E'\n'
      || 'المستخدم: ' || coalesce(v_email, new.user_id::text) || E'\n'
      || 'المبلغ: ' || trim_scale(new.amount)::text || ' USDT' || E'\n'
      || 'الحالة: ' || v_outcome || E'\n'
      || CASE WHEN v_reason <> '' THEN 'السبب: ' || v_reason || E'\n' ELSE '' END
      || 'رقم الطلب: ' || new.id::text || E'\n'
      || 'رقم المزوّد: ' || coalesce(new.provider_order_id, '-') || E'\n'
      || 'المنتج: ' || new.product_ref || E'\n'
      || 'الوقت: ' || to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI') || ' UTC';

    PERFORM net.http_post(
      url := v_url,
      headers := jsonb_build_object('Content-Type', 'application/json', 'x-webhook-secret', v_secret),
      body := jsonb_build_object(
        'type', v_type,
        'table', TG_TABLE_NAME,
        'schema', TG_TABLE_SCHEMA,
        'text', v_text,
        'urgent', v_urgent,
        'record', to_jsonb(new),
        'old_record', to_jsonb(old)
      )
    );
  EXCEPTION WHEN OTHERS THEN
    RAISE WARNING 'bitcall telegram alert failed: %', SQLERRM;
  END;

  RETURN new;
END;
$function$;

DROP TRIGGER IF EXISTS trg_notify_admin_telegram_bitcall_orders ON public.bitcall_service_orders;

CREATE TRIGGER trg_notify_admin_telegram_bitcall_orders
AFTER UPDATE OF status ON public.bitcall_service_orders
FOR EACH ROW
WHEN (old.status IS DISTINCT FROM new.status)
EXECUTE FUNCTION private.notify_admin_telegram_bitcall_order();
