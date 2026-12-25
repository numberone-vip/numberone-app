-- number_one_telegram_alerts_hardening.sql
-- Project: rlxcsnposxvsyhwtmgbz (Number One)
--
-- Scope (idempotent: CREATE OR REPLACE / IF NOT EXISTS, safe to run twice):
--   1. private.mask_phone_numbers()            hides phone numbers inside free text.
--   2. private.notify_admin_telegram_on_app_error_log()
--        - skips diagnostic categories (PUSH_REG_OK, SELF_HEAL, INBOUND_BOOT, INBOUND_SIP, INBOUND_NET)
--        - masks phone numbers in title / detail / device info
--        - can never break the INSERT into app_error_logs (whole body is guarded)
--   3. private.dispatch_telegram_alert()        adds a global flood cap on top of the per-event cooldown.
--   4. public.claim_provider_balance_alert()    also accepts the 'bitcall' provider.
--
-- The Arabic message text itself is built in the Edge Function (notify-admin-telegram), because the
-- database only sends structured payloads. Deploy that function from the repo as well.
-- Provider health / balance triggers are unchanged: they already dispatch through step 3.

-- 1) Phone masking ------------------------------------------------------------------------------
create or replace function private.mask_phone_numbers(p_text text)
returns text
language sql
immutable
set search_path = ''
as $$
  -- "+963 991 234 567" or any plain run of 9-15 digits becomes [رقم مخفي].
  -- Dates (2026-12-10) and short counters are left alone.
  select pg_catalog.regexp_replace(
           pg_catalog.regexp_replace(p_text, '\+\d[\d\s().-]{7,}\d', '[رقم مخفي]', 'g'),
           '\m\d{9,15}\M', '[رقم مخفي]', 'g');
$$;

-- 2) app_error_logs -> Telegram -------------------------------------------------------------------
create or replace function private.notify_admin_telegram_on_app_error_log()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_signature text;
  v_key text;
begin
  begin
    -- Diagnostics, not errors: no alert (keep this list equal to IGNORED_CATEGORIES in the Edge Function).
    if new.category in ('PUSH_REG_OK','SELF_HEAL','INBOUND_BOOT','INBOUND_SIP','INBOUND_NET') then
      return new;
    end if;

    v_signature := pg_catalog.left(
      pg_catalog.lower(pg_catalog.regexp_replace(coalesce(new.error_title,''),'[0-9]+','#','g')),
      160
    );
    v_key := 'app-error|' || coalesce(new.category,'UNKNOWN') || '|' || v_signature;

    perform private.dispatch_telegram_alert(
      v_key,
      pg_catalog.jsonb_build_object(
        'type','APP_ERROR',
        'schema','public',
        'table','app_error_logs',
        'record', pg_catalog.jsonb_build_object(
          'id', new.id,
          'category', new.category,
          'error_title', private.mask_phone_numbers(pg_catalog.left(new.error_title, 300)),
          'error_detail', private.mask_phone_numbers(pg_catalog.left(new.error_detail, 1500)),
          'device_info', private.mask_phone_numbers(pg_catalog.left(new.device_info, 200)),
          'app_version', new.app_version,
          'user_email', new.user_email,
          'created_at', new.created_at
        )
      ),
      case when new.category = 'FATAL_CRASH' then interval '2 minutes' else interval '5 minutes' end
    );
  exception when others then
    raise warning 'app_error_logs telegram trigger failed: %', sqlerrm;
  end;
  return new;
end;
$$;

-- 3) Dispatcher: per-event cooldown (unchanged) + global flood cap ----------------------------------
create index if not exists telegram_alert_dedupe_last_sent_idx
  on private.telegram_alert_dedupe (last_sent_at);

create or replace function private.dispatch_telegram_alert(
  p_event_key text,
  p_payload jsonb,
  p_cooldown interval default interval '00:05:00'
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_secret text;
  v_claimed boolean := false;
  v_recent integer;
  c_global_cap constant integer := 20;                      -- distinct alerts allowed per window
  c_global_window constant interval := interval '10 minutes';
begin
  if coalesce(p_event_key,'') = '' then return false; end if;

  perform pg_catalog.pg_advisory_xact_lock(
    pg_catalog.hashtextextended('telegram-alert:' || p_event_key, 0)
  );

  -- Global cap. Provider alerts and crashes always get through.
  if p_event_key not like 'provider-%' and p_event_key not like 'app-error|FATAL_CRASH|%' then
    select count(*) into v_recent
      from private.telegram_alert_dedupe d
     where d.last_sent_at > now() - c_global_window;
    if v_recent >= c_global_cap then
      update private.telegram_alert_dedupe
         set suppressed_count = suppressed_count + 1, updated_at = now()
       where event_key = p_event_key;
      return false;
    end if;
  end if;

  insert into private.telegram_alert_dedupe(event_key,last_sent_at,updated_at)
  values (p_event_key,now(),now())
  on conflict (event_key) do update
    set last_sent_at = excluded.last_sent_at, updated_at = now()
    where private.telegram_alert_dedupe.last_sent_at <= now() - p_cooldown
  returning true into v_claimed;

  if not coalesce(v_claimed,false) then
    update private.telegram_alert_dedupe
       set suppressed_count = suppressed_count + 1, updated_at = now()
     where event_key = p_event_key;
    return false;
  end if;

  select decrypted_secret into v_secret
    from vault.decrypted_secrets
   where name = 'telegram_webhook_secret'
   limit 1;

  if coalesce(v_secret,'') = '' then
    raise warning 'Telegram webhook secret is missing from Vault';
    return false;
  end if;

  perform net.http_post(
    url := 'https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/notify-admin-telegram',
    headers := pg_catalog.jsonb_build_object(
      'Content-Type','application/json',
      'x-webhook-secret',v_secret
    ),
    body := coalesce(p_payload,'{}'::jsonb)
  );
  return true;
exception when others then
  raise warning 'Telegram alert dispatch failed: %', sqlerrm;
  return false;
end;
$$;

-- 4) Balance claim: allow Bitcall as a monitored provider --------------------------------------------
create or replace function public.claim_provider_balance_alert(
  p_provider text,
  p_balance numeric,
  p_currency text default 'USD'
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_claimed boolean := false;
begin
  if p_provider not in ('telnyx','fivesim','bitcall') or p_balance is null then
    raise exception 'Invalid provider or balance';
  end if;

  insert into private.provider_balance_alert_state
    (provider, last_alert_at, last_balance, currency, updated_at)
  values
    (p_provider, now(), p_balance, coalesce(p_currency,'USD'), now())
  on conflict (provider) do update
    set last_alert_at = excluded.last_alert_at,
        last_balance = excluded.last_balance,
        currency = excluded.currency,
        updated_at = now()
    where private.provider_balance_alert_state.last_alert_at is null
       or private.provider_balance_alert_state.last_alert_at <= now() - interval '12 hours'
  returning true into v_claimed;

  return coalesce(v_claimed, false);
end;
$$;
