-- DRAFT — apply after reconciling migrations. No app code calls the legacy RPC
-- (the app uses wallet_create_deposit_request_v2). Reversible with a grant.
begin;
revoke execute on function public.wallet_create_deposit_request(numeric) from authenticated, anon, public;
commit;
