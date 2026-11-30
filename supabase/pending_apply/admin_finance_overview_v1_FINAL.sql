-- ============================================================================
-- Number One — Admin finance overview (v1). FINAL FOR REVIEW. Apply manually.
-- Admin only. Read-only. Every figure comes from the ledgers, not from the app.
-- ============================================================================

begin;

create or replace function public.admin_finance_overview()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_deposits_total numeric;
  v_deposits_count integer;
  v_call_charges numeric;
  v_call_count integer;
  v_no_answer_fees numeric;
  v_no_answer_count integer;
  v_num_revenue numeric;
  v_num_cost numeric;
  v_num_count integer;
  v_recent jsonb;
begin
  if not private.is_admin() then
    raise exception 'admin only';
  end if;

  select coalesce(sum(amount), 0), count(*)::integer into v_deposits_total, v_deposits_count
    from public.wallet_transactions
   where transaction_type = 'deposit' and direction = 'credit';

  select coalesce(sum(amount), 0), count(*)::integer into v_call_charges, v_call_count
    from public.wallet_transactions
   where transaction_type = 'voice_call' and direction = 'debit';

  select coalesce(sum(amount), 0), count(*)::integer into v_no_answer_fees, v_no_answer_count
    from public.wallet_transactions
   where transaction_type = 'call_no_answer_fee' and direction = 'debit';

  select coalesce(sum(charged_price), 0), coalesce(sum(base_price), 0), count(*)::integer
    into v_num_revenue, v_num_cost, v_num_count
    from private.virtual_number_activations;

  select coalesce(jsonb_agg(r order by r.created_at desc), '[]'::jsonb) into v_recent
  from (
    select a.created_at, u.email, a.base_price, a.charged_price,
           (a.charged_price - a.base_price) as profit
      from private.virtual_number_activations a
      left join auth.users u on u.id = a.user_id
     order by a.created_at desc
     limit 10
  ) r;

  return jsonb_build_object(
    'users_balances_total', (select coalesce(sum(w.balance), 0) from public.wallets w),
    'deposits_total', v_deposits_total,
    'deposits_count', v_deposits_count,
    'deposit_fee_per_unit', 0.50,
    'deposit_fee_estimate', round(v_deposits_count * 0.50, 2),
    'calls_revenue', v_call_charges,
    'calls_count', v_call_count,
    'no_answer_fees', v_no_answer_fees,
    'no_answer_count', v_no_answer_count,
    'calls_provider_cost', null,
    'numbers_revenue', v_num_revenue,
    'numbers_provider_cost', v_num_cost,
    'numbers_profit', round(v_num_revenue - v_num_cost, 8),
    'numbers_count', v_num_count,
    'recent_numbers', v_recent
  );
end;
$$;

revoke all on function public.admin_finance_overview() from public, anon;
grant execute on function public.admin_finance_overview() to authenticated;

commit;
