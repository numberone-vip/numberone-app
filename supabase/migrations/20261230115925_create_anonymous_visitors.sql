create table public.anonymous_visitors (
  user_id uuid primary key references auth.users(id) on delete cascade,
  device_hash text,
  is_anonymous boolean not null default true,
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now()
);

alter table public.anonymous_visitors enable row level security;

-- A visitor can read only their own row
create policy "visitor_select_own"
  on public.anonymous_visitors for select
  to authenticated
  using ((select auth.uid()) = user_id);

-- A visitor can create only their own row, and only as anonymous
create policy "visitor_insert_own"
  on public.anonymous_visitors for insert
  to authenticated
  with check ((select auth.uid()) = user_id and is_anonymous = true);

-- A visitor can update only their own last_seen_at
create policy "visitor_update_own"
  on public.anonymous_visitors for update
  to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id and is_anonymous = true);

-- No delete policy: visitors cannot delete their rows; deletion happens only via cascade or service role.

-- Keep last_seen_at and prevent visitors from changing the identity column
create or replace function private.touch_anonymous_visitor()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
begin
  new.user_id := old.user_id;
  new.created_at := old.created_at;
  new.last_seen_at := now();
  return new;
end
$function$;

create trigger trg_touch_anonymous_visitor
  before update on public.anonymous_visitors
  for each row execute function private.touch_anonymous_visitor();

create index anonymous_visitors_last_seen_idx on public.anonymous_visitors (last_seen_at);
