-- ============================================================================
-- Central pricing for every paid service in the app.
--
-- One row (public.app_pricing_config) holds the profit margins, minimum profits, call
-- cost and fees for: 5SIM numbers, Telnyx numbers, Telnyx calls, Bitcall eSIM, Bitcall HLR,
-- and the deposit/transfer fees. Edit it in the Supabase table editor or through
-- admin_set_app_pricing(); the next request uses the new values. No app update needed.
--
-- The single formula lives in SQL (app_price_bulk):
--     sell = ceil_to_cent( greatest( cost * (1 + percent/100), cost + min_profit ) )
--
-- Existing functions that read their own settings are kept in sync by triggers:
--   * private.virtual_number_settings (5SIM, read by fivesim-api)
--   * public.telnyx_config            (Telnyx numbers and calls, read by the Telnyx functions)
-- ============================================================================

-- ---------------------------------------------------------------- table ----

create table if not exists public.app_pricing_config (
  singleton                          boolean primary key default true check (singleton),

  fivesim_profit_percent             numeric(8,4)  not null default 20   check (fivesim_profit_percent between 0 and 500),
  fivesim_min_profit_usdt            numeric(12,4) not null default 0.20 check (fivesim_min_profit_usdt >= 0),

  telnyx_number_profit_percent       numeric(8,4)  not null default 20   check (telnyx_number_profit_percent between 0 and 500),
  telnyx_number_min_profit_usdt      numeric(12,4) not null default 0.20 check (telnyx_number_min_profit_usdt >= 0),

  telnyx_call_profit_percent         numeric(8,4)  not null default 20   check (telnyx_call_profit_percent between 0 and 500),
  telnyx_call_min_profit_usdt        numeric(12,4) not null default 0.20 check (telnyx_call_min_profit_usdt >= 0),
  -- Provider cost per call minute in USD. NULL means "do not touch telnyx_config.voice_rate_per_min".
  telnyx_call_cost_per_min_usd       numeric(12,6) check (telnyx_call_cost_per_min_usd is null or telnyx_call_cost_per_min_usd >= 0),

  esim_profit_percent                numeric(8,4)  not null default 20   check (esim_profit_percent between 0 and 500),
  esim_min_profit_usdt               numeric(12,4) not null default 0.20 check (esim_min_profit_usdt >= 0),

  hlr_profit_percent                 numeric(8,4)  not null default 20   check (hlr_profit_percent between 0 and 500),
  hlr_min_profit_usdt                numeric(12,4) not null default 0.20 check (hlr_min_profit_usdt >= 0),

  deposit_fee_usdt                   numeric(12,4) not null default 0.10 check (deposit_fee_usdt >= 0),
  transfer_fee_usdt                  numeric(12,4) not null default 0.10 check (transfer_fee_usdt >= 0),
  min_deposit_usd                    numeric(12,4) not null default 5    check (min_deposit_usd >= 0),

  -- Last good EUR->USD rate, written by the Bitcall edge functions (used only when the live feed fails).
  fx_eur_usd_last                    numeric(12,6),
  fx_fetched_at                      timestamptz,

  updated_at                         timestamptz not null default now()
);

-- Carry over values from the earlier Bitcall-only table, if it exists.
do $$
begin
  if to_regclass('public.bitcall_pricing_config') is not null then
    insert into public.app_pricing_config (singleton)
    values (true) on conflict (singleton) do nothing;
    update public.app_pricing_config a set
      esim_profit_percent = coalesce(b.esim_profit_percent, a.esim_profit_percent),
      esim_min_profit_usdt = coalesce(b.esim_min_profit_usdt, a.esim_min_profit_usdt),
      hlr_profit_percent = coalesce(b.hlr_profit_percent, a.hlr_profit_percent),
      hlr_min_profit_usdt = coalesce(b.hlr_min_profit_usdt, a.hlr_min_profit_usdt),
      fx_eur_usd_last = b.fx_eur_usd_last,
      fx_fetched_at = b.fx_fetched_at
    from public.bitcall_pricing_config b
    where a.singleton and b.singleton;
  end if;
end;
$$;

insert into public.app_pricing_config (singleton) values (true)
on conflict (singleton) do nothing;

-- Only service_role and security-definer functions touch the table directly.
alter table public.app_pricing_config enable row level security;
revoke all on public.app_pricing_config from public, anon, authenticated;

-- ------------------------------------------------------------- formula ----

-- Sell prices for many provider costs at once, all in USD/USDT.
create or replace function public.app_price_bulk(p_service text, p_costs numeric[])
returns numeric[]
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  cfg public.app_pricing_config%rowtype;
  pct numeric;
  minp numeric;
  c numeric;
  v numeric;
  out numeric[] := '{}';
begin
  select * into cfg from public.app_pricing_config where singleton;
  if not found then raise exception 'PRICING_NOT_CONFIGURED'; end if;

  case p_service
    when 'fivesim' then pct := cfg.fivesim_profit_percent; minp := cfg.fivesim_min_profit_usdt;
    when 'telnyx_number' then pct := cfg.telnyx_number_profit_percent; minp := cfg.telnyx_number_min_profit_usdt;
    when 'telnyx_call' then pct := cfg.telnyx_call_profit_percent; minp := cfg.telnyx_call_min_profit_usdt;
    when 'esim' then pct := cfg.esim_profit_percent; minp := cfg.esim_min_profit_usdt;
    when 'hlr' then pct := cfg.hlr_profit_percent; minp := cfg.hlr_min_profit_usdt;
    else raise exception 'UNKNOWN_SERVICE %', p_service;
  end case;

  foreach c in array coalesce(p_costs, '{}') loop
    if c is null or c < 0 then raise exception 'INVALID_COST'; end if;
    v := greatest(c * (1 + pct / 100), c + minp);
    -- Round UP to the cent: the customer never pays less than the formula.
    out := out || (ceil(round(v, 8) * 100) / 100);
  end loop;
  return out;
end;
$$;

-- Margin in percent for one service (used by functions that show it to the user).
create or replace function public.app_margin_percent(p_service text)
returns numeric
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  cfg public.app_pricing_config%rowtype;
begin
  select * into cfg from public.app_pricing_config where singleton;
  if not found then raise exception 'PRICING_NOT_CONFIGURED'; end if;
  case p_service
    when 'fivesim' then return cfg.fivesim_profit_percent;
    when 'telnyx_number' then return cfg.telnyx_number_profit_percent;
    when 'telnyx_call' then return cfg.telnyx_call_profit_percent;
    when 'esim' then return cfg.esim_profit_percent;
    when 'hlr' then return cfg.hlr_profit_percent;
    else raise exception 'UNKNOWN_SERVICE %', p_service;
  end case;
end;
$$;

-- ------------------------------------------------------ public readers ----

-- Fees only: safe for every signed-in user (the app shows them before a deposit or transfer).
create or replace function public.app_pricing_public()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
  select pg_catalog.jsonb_build_object(
    'deposit_fee_usdt', deposit_fee_usdt,
    'transfer_fee_usdt', transfer_fee_usdt,
    'min_deposit_usd', min_deposit_usd
  )
  from public.app_pricing_config where singleton;
$$;

create or replace function public.app_pricing_is_admin()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (select 1 from public.admin_users au where au.user_id = auth.uid());
$$;

-- Full configuration, admins only.
create or replace function public.admin_app_pricing_get()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
  if not public.app_pricing_is_admin() then raise exception 'admin_only'; end if;
  return (select pg_catalog.to_jsonb(c) - 'singleton' from public.app_pricing_config c where c.singleton);
end;
$$;

-- Partial update, admins only. Keys not sent keep their value. Unknown keys are rejected.
create or replace function public.admin_set_app_pricing(p_patch jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  allowed text[] := array[
    'fivesim_profit_percent', 'fivesim_min_profit_usdt',
    'telnyx_number_profit_percent', 'telnyx_number_min_profit_usdt',
    'telnyx_call_profit_percent', 'telnyx_call_min_profit_usdt', 'telnyx_call_cost_per_min_usd',
    'esim_profit_percent', 'esim_min_profit_usdt',
    'hlr_profit_percent', 'hlr_min_profit_usdt',
    'deposit_fee_usdt', 'transfer_fee_usdt', 'min_deposit_usd'
  ];
begin
  if not public.app_pricing_is_admin() then raise exception 'admin_only'; end if;
  if p_patch is null or jsonb_typeof(p_patch) <> 'object' then raise exception 'INVALID_PATCH'; end if;
  if exists (select 1 from jsonb_object_keys(p_patch) k where not (k = any (allowed))) then
    raise exception 'UNKNOWN_KEY';
  end if;

  update public.app_pricing_config set
    fivesim_profit_percent       = case when p_patch ? 'fivesim_profit_percent' then (p_patch->>'fivesim_profit_percent')::numeric else fivesim_profit_percent end,
    fivesim_min_profit_usdt      = case when p_patch ? 'fivesim_min_profit_usdt' then (p_patch->>'fivesim_min_profit_usdt')::numeric else fivesim_min_profit_usdt end,
    telnyx_number_profit_percent = case when p_patch ? 'telnyx_number_profit_percent' then (p_patch->>'telnyx_number_profit_percent')::numeric else telnyx_number_profit_percent end,
    telnyx_number_min_profit_usdt= case when p_patch ? 'telnyx_number_min_profit_usdt' then (p_patch->>'telnyx_number_min_profit_usdt')::numeric else telnyx_number_min_profit_usdt end,
    telnyx_call_profit_percent   = case when p_patch ? 'telnyx_call_profit_percent' then (p_patch->>'telnyx_call_profit_percent')::numeric else telnyx_call_profit_percent end,
    telnyx_call_min_profit_usdt  = case when p_patch ? 'telnyx_call_min_profit_usdt' then (p_patch->>'telnyx_call_min_profit_usdt')::numeric else telnyx_call_min_profit_usdt end,
    telnyx_call_cost_per_min_usd = case when p_patch ? 'telnyx_call_cost_per_min_usd' then (p_patch->>'telnyx_call_cost_per_min_usd')::numeric else telnyx_call_cost_per_min_usd end,
    esim_profit_percent          = case when p_patch ? 'esim_profit_percent' then (p_patch->>'esim_profit_percent')::numeric else esim_profit_percent end,
    esim_min_profit_usdt         = case when p_patch ? 'esim_min_profit_usdt' then (p_patch->>'esim_min_profit_usdt')::numeric else esim_min_profit_usdt end,
    hlr_profit_percent           = case when p_patch ? 'hlr_profit_percent' then (p_patch->>'hlr_profit_percent')::numeric else hlr_profit_percent end,
    hlr_min_profit_usdt          = case when p_patch ? 'hlr_min_profit_usdt' then (p_patch->>'hlr_min_profit_usdt')::numeric else hlr_min_profit_usdt end,
    deposit_fee_usdt             = case when p_patch ? 'deposit_fee_usdt' then (p_patch->>'deposit_fee_usdt')::numeric else deposit_fee_usdt end,
    transfer_fee_usdt            = case when p_patch ? 'transfer_fee_usdt' then (p_patch->>'transfer_fee_usdt')::numeric else transfer_fee_usdt end,
    min_deposit_usd              = case when p_patch ? 'min_deposit_usd' then (p_patch->>'min_deposit_usd')::numeric else min_deposit_usd end,
    updated_at = now()
  where singleton;

  return public.admin_app_pricing_get();
end;
$$;

-- ---------------------------------------------------------- sync ----

-- Pushes central values into the tables that the existing functions read.
create or replace function public.app_pricing_sync_providers()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  cfg public.app_pricing_config%rowtype;
  call_rate numeric;
begin
  select * into cfg from public.app_pricing_config where singleton;
  if not found then return; end if;

  -- 5SIM: fivesim-api applies margin_percent to the provider base price.
  update private.virtual_number_settings set
    margin_mode = 'percent',
    margin_percent = cfg.fivesim_profit_percent,
    updated_at = now()
  where singleton = true;

  -- Telnyx numbers: telnyx-search-numbers reads markup_percent (kept as a mirror).
  update public.telnyx_config set
    markup_percent = cfg.telnyx_number_profit_percent,
    updated_at = now()
  where id = true;

  -- Telnyx calls: only when a provider cost per minute is configured.
  if cfg.telnyx_call_cost_per_min_usd is not null then
    call_rate := (
      public.app_price_bulk(
        'telnyx_call'::text,
        array[cfg.telnyx_call_cost_per_min_usd]::numeric[],
        null::text,
        null::text
      )
    )[1];
    update public.telnyx_config set
      voice_rate_per_min = call_rate,
      updated_at = now()
    where id = true;
  end if;
end;
$$;

create or replace function public.app_pricing_sync_trigger()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  perform public.app_pricing_sync_providers();
  return new;
end;
$$;

drop trigger if exists app_pricing_sync on public.app_pricing_config;
create trigger app_pricing_sync
  after insert or update of
    fivesim_profit_percent, fivesim_min_profit_usdt,
    telnyx_number_profit_percent, telnyx_number_min_profit_usdt,
    telnyx_call_profit_percent, telnyx_call_min_profit_usdt, telnyx_call_cost_per_min_usd
  on public.app_pricing_config
  for each row execute function public.app_pricing_sync_trigger();

-- Old admin screens write telnyx_config.markup_percent directly. Forward that write to the
-- central row, so there is one source of truth. pg_trigger_depth() = 1 means a direct write;
-- a write made by the sync above is nested (depth > 1) and is not forwarded again.
create or replace function public.telnyx_config_markup_forward()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if pg_trigger_depth() = 1 and new.markup_percent is distinct from old.markup_percent then
    update public.app_pricing_config set
      telnyx_number_profit_percent = new.markup_percent,
      updated_at = now()
    where singleton;
  end if;
  return new;
end;
$$;

-- AFTER (not BEFORE): the forwarded write may cause a nested update of this same telnyx_config row,
-- which PostgreSQL does not allow from a BEFORE row trigger.
drop trigger if exists telnyx_config_markup_forward on public.telnyx_config;
create trigger telnyx_config_markup_forward
  after update of markup_percent on public.telnyx_config
  for each row execute function public.telnyx_config_markup_forward();

-- ------------------------------------------------------- privileges ----

revoke all on function public.app_price_bulk(text, numeric[]) from public, anon, authenticated;
revoke all on function public.app_margin_percent(text) from public, anon, authenticated;
revoke all on function public.app_pricing_is_admin() from public, anon, authenticated;
revoke all on function public.admin_app_pricing_get() from public, anon;
revoke all on function public.admin_set_app_pricing(jsonb) from public, anon;
revoke all on function public.app_pricing_public() from public, anon;
revoke all on function public.app_pricing_sync_providers() from public, anon, authenticated;

grant execute on function public.app_price_bulk(text, numeric[]) to service_role;
grant execute on function public.app_margin_percent(text) to service_role;
grant execute on function public.app_pricing_public() to authenticated, service_role;
grant execute on function public.app_pricing_is_admin() to authenticated, service_role;
grant execute on function public.admin_app_pricing_get() to authenticated, service_role;
grant execute on function public.admin_set_app_pricing(jsonb) to authenticated, service_role;
grant execute on function public.app_pricing_sync_providers() to service_role;

-- Apply the current values to the existing tables now.
select public.app_pricing_sync_providers();
