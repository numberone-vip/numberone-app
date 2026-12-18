CREATE TABLE IF NOT EXISTS public.five_sim_push_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  activation_id text NOT NULL,
  status text NOT NULL,
  sms_code text NOT NULL DEFAULT '',
  payload jsonb,
  received_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (activation_id, status, sms_code)
);

ALTER TABLE public.five_sim_push_events ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.five_sim_push_events FROM PUBLIC, anon, authenticated;
GRANT SELECT, INSERT ON TABLE public.five_sim_push_events TO service_role;
