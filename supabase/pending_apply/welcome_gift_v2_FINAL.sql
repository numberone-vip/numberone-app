-- ============================================================================
-- Number One — Welcome gift number (v2, single shared number). FINAL FOR REVIEW.
-- Replaces the unapplied v1 draft. Apply manually after reconciling migrations.
--
-- Rules:
--   * One shared gift number, stored in app_settings.welcome_gift_number.
--     Change it from the dashboard; no app update needed.
--   * Each account receives it once (welcome_gifts is the record).
--   * Only accounts with a confirmed email receive it.
--   * Nothing touches wallets or balances.
-- ============================================================================

begin;

alter table public.app_settings
  add column if not exists welcome_gift_number text;

-- Set the shared number (replace with yours):
-- update public.app_settings set welcome_gift_number = '+1XXXXXXXXXX' where singleton;

create table if not exists public.welcome_gifts (
  user_id       uuid primary key references auth.users(id) on delete cascade,
  phone_number  text not null,
  granted_at    timestamptz not null default now()
);

alter table public.welcome_gifts enable row level security;
-- No policies on purpose: only the function below reads or writes this table.

create or replace function public.get_or_claim_welcome_gift()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_confirmed boolean;
  v_existing text;
  v_number text;
begin
  if v_uid is null then raise exception 'not authenticated'; end if;

  -- Serialize concurrent calls for the same user.
  perform pg_advisory_xact_lock(hashtext('welcome_gift:' || v_uid::text));

  -- Already granted: return the same number.
  select g.phone_number into v_existing
    from public.welcome_gifts g where g.user_id = v_uid;
  if found then
    return jsonb_build_object('available', true, 'phone_number', v_existing);
  end if;

  -- Only confirmed emails qualify.
  select (u.email_confirmed_at is not null) into v_confirmed
    from auth.users u where u.id = v_uid;
  if not coalesce(v_confirmed, false) then
    return jsonb_build_object('available', false, 'reason', 'email_not_confirmed');
  end if;

  select nullif(btrim(s.welcome_gift_number), '') into v_number
    from public.app_settings s where s.singleton limit 1;
  if v_number is null then
    return jsonb_build_object('available', false, 'reason', 'no_number_configured');
  end if;

  insert into public.welcome_gifts (user_id, phone_number) values (v_uid, v_number);

  return jsonb_build_object('available', true, 'phone_number', v_number);
end;
$$;

revoke all on function public.get_or_claim_welcome_gift() from public, anon;
grant execute on function public.get_or_claim_welcome_gift() to authenticated;

commit;
