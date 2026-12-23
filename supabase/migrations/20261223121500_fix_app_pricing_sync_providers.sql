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

  update private.virtual_number_settings set
    margin_mode = 'percent',
    margin_percent = cfg.fivesim_profit_percent,
    updated_at = now()
  where singleton = true;

  update public.telnyx_config set
    markup_percent = cfg.telnyx_number_profit_percent,
    updated_at = now()
  where id = true;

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
