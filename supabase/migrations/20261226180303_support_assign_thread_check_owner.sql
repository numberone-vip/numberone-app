-- Guard support thread assignment to verify thread ownership / authorized caller
CREATE OR REPLACE FUNCTION public.support_assign_thread_check_owner(
  p_thread_id uuid,
  p_assignee_id uuid
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner_id uuid;
BEGIN
  SELECT user_id INTO v_owner_id
  FROM public.support_threads
  WHERE id = p_thread_id;

  IF v_owner_id IS NULL THEN
    RAISE EXCEPTION 'Thread not found: %', p_thread_id;
  END IF;

  IF auth.uid() IS DISTINCT FROM v_owner_id THEN
    RAISE EXCEPTION 'Not authorized to assign thread %', p_thread_id;
  END IF;

  UPDATE public.support_threads
  SET assigned_to = p_assignee_id,
      updated_at = now()
  WHERE id = p_thread_id;

  RETURN true;
END;
$$;
