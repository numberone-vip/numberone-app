-- Claims a number for deletion. Moves NO money: the refund happens only
-- after Telnyx confirms, via service_telnyx_user_delete (service_role only).
create or replace function public.telnyx_user_delete_number(
  p_number_id uuid,
  p_confirm boolean
)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $fn$
declare
  v_uid  uuid := auth.uid();
  n      public.telnyx_numbers%rowtype;
  v_from timestamptz;
begin
  if v_uid is null then
    raise exception 'unauthenticated' using errcode = '42501';
  end if;
  if private.is_guest() then
    raise exception 'guest_not_allowed' using errcode = '42501';
  end if;
  perform private.assert_not_banned(v_uid);

  if p_confirm is not true then
    raise exception 'confirmation_required' using errcode = '22023';
  end if;

  select * into n
  from public.telnyx_numbers
  where id = p_number_id and user_id = v_uid
  for update;

  if not found or n.telnyx_released_at is not null then
    raise exception 'not_found' using errcode = 'P0002';
  end if;

  if n.status not in ('active', 'renewal_due', 'cancelled', 'cancel_pending') then
    raise exception 'not_deletable' using errcode = 'P0001';
  end if;

  select c.no_refund_from into v_from
  from public.telnyx_config c
  where c.id = true;

  update public.telnyx_numbers
  set status = 'cancel_pending', auto_renew = false, updated_at = now()
  where id = n.id;

  return jsonb_build_object(
    'number_id', n.id,
    'telnyx_number_id', n.telnyx_number_id,
    'previous_status', n.status,
    'previous_auto_renew', n.auto_renew,
    'release_attempts', n.release_attempts,
    'refund_eligible', v_from is null or n.created_at < v_from
  );
end
$fn$;

revoke all on function public.telnyx_user_delete_number(uuid, boolean) from public, anon;
grant execute on function public.telnyx_user_delete_number(uuid, boolean) to authenticated;
