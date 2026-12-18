create table if not exists public.five_sim_push_events (
  id bigserial primary key,
  activation_id text not null unique,
  status text not null,
  sms_code text default '',
  payload jsonb,
  created_at timestamptz not null default now()
);

alter table public.five_sim_push_events enable row level security;

notify pgrst, 'reload schema';
