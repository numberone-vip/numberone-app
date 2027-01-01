-- 1) Sync rows whose receipt file is already gone from storage
create or replace function public.mark_missing_receipts_deleted(p_secret text)
returns integer
language plpgsql
security definer
set search_path to ''
as $function$
declare
  n integer;
begin
  if p_secret is null or p_secret is distinct from
     (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'cleanup_cron_secret') then
    raise exception 'forbidden' using errcode = '42501';
  end if;

  update public.wallet_deposit_requests d
     set receipt_deleted_at = now()
   where d.receipt_path is not null
     and d.receipt_deleted_at is null
     and d.status in ('credited', 'rejected')
     and coalesce(d.credited_at, d.reviewed_at, d.created_at) < now() - interval '30 days'
     and not exists (
       select 1 from storage.objects o
        where o.bucket_id = 'payment-receipts' and o.name = d.receipt_path
     );

  get diagnostics n = row_count;
  return n;
end
$function$;

revoke all on function public.mark_missing_receipts_deleted(text) from public, anon, authenticated;

-- 2) Mark the two already-missing receipts right away
select public.mark_missing_receipts_deleted((select decrypted_secret from vault.decrypted_secrets where name = 'cleanup_cron_secret'));

-- 3) Run the sync inside the daily cleanup, after the receipt cleanup call
create or replace function private.daily_cleanup()
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare
  v_logs integer;
  v_marked integer;
begin
  delete from public.app_error_logs where created_at < now() - interval '7 days';
  get diagnostics v_logs = row_count;

  perform net.http_post(
    url := 'https://rlxcsnposxvsyhwtmgbz.supabase.co/functions/v1/cleanup-receipts',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-cron-secret', (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'cleanup_cron_secret')),
    body := '{}'::jsonb,
    timeout_milliseconds := 20000);

  v_marked := public.mark_missing_receipts_deleted(
    (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'cleanup_cron_secret'));

  return jsonb_build_object('error_logs_deleted', v_logs, 'receipts_marked_missing', v_marked);
end
$function$;
