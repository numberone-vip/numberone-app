create or replace function public.verify_telegram_webhook_secret(p_secret text)
returns boolean language sql stable security definer set search_path to '' as $$
  select coalesce(p_secret,'') <> '' and exists (
    select 1 from vault.decrypted_secrets
    where name = 'telegram_webhook_secret' and decrypted_secret = p_secret
  );
$$;
revoke all on function public.verify_telegram_webhook_secret(text) from public, anon, authenticated;
grant execute on function public.verify_telegram_webhook_secret(text) to service_role;
