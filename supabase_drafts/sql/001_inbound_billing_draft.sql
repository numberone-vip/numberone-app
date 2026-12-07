-- DRAFT. NOT APPLIED. Review before running in any environment.
-- Inbound calls are billed only for the time after the caller was answered (call.answered).
-- It reuses charge_telnyx_voice_call, which bills the owner of p_from_number, so for an
-- inbound call the owner is passed as p_from_number and the caller as p_to_number.
-- The existing outbound path is not changed.

create or replace function public.charge_telnyx_inbound_call(
  p_call_control_id text,
  p_owner_number text,
  p_caller_number text,
  p_answered_at timestamptz,
  p_ended_at timestamptz
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_seconds integer;
begin
  if coalesce((auth.jwt() ->> 'role'), '') <> 'service_role' then
    raise exception 'Service role required' using errcode = '42501';
  end if;
  -- Never bill a call that was not answered (no call.answered event): ringing, 480, 603, 487 are free.
  if p_answered_at is null then
    return jsonb_build_object('status', 'not_answered');
  end if;
  v_seconds := greatest(0, floor(extract(epoch from (coalesce(p_ended_at, now()) - p_answered_at)))::int);
  return public.charge_telnyx_voice_call(p_call_control_id, p_owner_number, p_caller_number, v_seconds);
end;
$$;

-- Reminder: the webhook currently calls charge_telnyx_voice_call with the EXTERNAL caller as
-- p_from_number, which raises "number not found" and is skipped silently. Inbound calls are
-- therefore never billed today. Switching the webhook to this function is a production change
-- and must be tested on the test number first.
