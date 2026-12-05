create or replace function public.virtual_numbers_get_my_latest_activation(p_user_id uuid)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
  select private.virtual_number_activation_json(a.activation_id)
  from private.virtual_number_activations a
  where a.user_id = p_user_id
    and a.is_hidden = false
    and (
      a.created_at >= now() - interval '20 minutes'
      or upper(a.status) in ('PENDING', 'PROVIDER_STARTED')
    )
  order by a.created_at desc
  limit 1;
$$;
