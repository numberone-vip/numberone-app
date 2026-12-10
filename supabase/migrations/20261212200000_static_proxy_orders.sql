-- ============================================================================
-- Static Proxy (ISP / IPv4) sales via Proxy-Seller Reseller API
-- ============================================================================

-- 1) Pricing: markup percentage used by the proxy-seller-service edge function.
create table if not exists public.app_pricing_config (
  key        text primary key,
  value      numeric not null,
  updated_at timestamptz not null default now()
);

insert into public.app_pricing_config (key, value)
values ('proxy_seller_markup_pct', 50)
on conflict (key) do update set value = excluded.value, updated_at = now();

-- 2) Provider base rates (USDT per day, BEFORE markup).
--    PLACEHOLDER VALUES: replace with the real Proxy-Seller tariff before going live.
create table if not exists public.proxy_seller_base_rates (
  proxy_type      text not null check (proxy_type in ('isp', 'ipv4')),
  country_code    text not null check (country_code in ('US','DE','GB','NL','FR','AE','TR','CA')),
  daily_rate_usdt numeric(10,4) not null check (daily_rate_usdt > 0),
  primary key (proxy_type, country_code)
);

insert into public.proxy_seller_base_rates (proxy_type, country_code, daily_rate_usdt) values
  ('isp',  'US', 0.2000), ('isp',  'DE', 0.2000), ('isp',  'GB', 0.2000), ('isp',  'NL', 0.1800),
  ('isp',  'FR', 0.1800), ('isp',  'AE', 0.2200), ('isp',  'TR', 0.1600), ('isp',  'CA', 0.2000),
  ('ipv4', 'US', 0.1200), ('ipv4', 'DE', 0.1200), ('ipv4', 'GB', 0.1200), ('ipv4', 'NL', 0.1000),
  ('ipv4', 'FR', 0.1000), ('ipv4', 'AE', 0.1400), ('ipv4', 'TR', 0.0900), ('ipv4', 'CA', 0.1200)
on conflict (proxy_type, country_code) do nothing;

-- 3) Orders table.
create table if not exists public.static_proxy_orders (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null references auth.users(id) on delete cascade,
  request_key       text not null unique,            -- idempotency key from the app
  status            text not null default 'pending'
                    check (status in ('pending', 'active', 'failed', 'expired')),
  ip                inet,
  port_http         integer,
  port_socks5       integer,
  username          text,
  password          text,
  country_code      text not null,
  country_name      text not null,
  proxy_type        text not null check (proxy_type in ('isp', 'ipv4')),
  period_days       integer not null check (period_days in (7, 14, 30, 90)),
  price_usdt        numeric(10,2) not null check (price_usdt >= 0),
  provider_order_id text,
  expires_at        timestamptz,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now()
);

create index if not exists static_proxy_orders_user_idx
  on public.static_proxy_orders (user_id, created_at desc);

alter table public.static_proxy_orders enable row level security;

-- Users may read only their own proxies. Writes happen only through the edge
-- function using the service role, so no insert/update/delete policy is granted
-- to authenticated clients.
drop policy if exists "static_proxy_orders_select_own" on public.static_proxy_orders;
create policy "static_proxy_orders_select_own"
  on public.static_proxy_orders
  for select
  to authenticated
  using (auth.uid() = user_id);

-- 4) Atomic wallet operations. Assumes public.wallets(user_id uuid pk, balance_usdt numeric).
create or replace function public.debit_wallet(p_user uuid, p_amount numeric)
returns numeric
language plpgsql
security definer
set search_path = public
as $$
declare
  new_balance numeric;
begin
  update public.wallets
     set balance_usdt = balance_usdt - p_amount
   where user_id = p_user
     and balance_usdt >= p_amount
  returning balance_usdt into new_balance;

  if not found then
    raise exception 'INSUFFICIENT_BALANCE' using errcode = 'P0001';
  end if;
  return new_balance;
end;
$$;

create or replace function public.credit_wallet(p_user uuid, p_amount numeric)
returns numeric
language plpgsql
security definer
set search_path = public
as $$
declare
  new_balance numeric;
begin
  update public.wallets
     set balance_usdt = balance_usdt + p_amount
   where user_id = p_user
  returning balance_usdt into new_balance;

  if not found then
    raise exception 'WALLET_NOT_FOUND' using errcode = 'P0002';
  end if;
  return new_balance;
end;
$$;

revoke all on function public.debit_wallet(uuid, numeric) from public, anon, authenticated;
revoke all on function public.credit_wallet(uuid, numeric) from public, anon, authenticated;
grant execute on function public.debit_wallet(uuid, numeric) to service_role;
grant execute on function public.credit_wallet(uuid, numeric) to service_role;
