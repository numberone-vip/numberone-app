# Number One — Stage 2: Edge Functions

Deploy: copy `supabase/functions/*` and `supabase/config.toml` into the repo, then
`supabase functions deploy <name>` for each changed function. Set nothing new except
`SHAM_WEBHOOK_SECRET` (already required by the original function).

## fivesim-api
- FIXED (deploy blocker): the repo copy did not parse. It contained a duplicated
  handler tail after the main `Deno.serve` closed. Removed. Single handler now.
- FIXED (money): `buy_rent` ignored the wallet reservation, so a retry after an
  ambiguous 5SIM error could purchase the same rental twice. It now follows the same
  reservation rules as `purchase`.
- FIXED (IDOR): `rent_inbox` accepted any provider rent id. It now requires an
  activation id owned by the caller and resolves the provider id server-side.
  The Android app does not call this action.
- FIXED (lost numbers): linking a bought 5SIM order to its reservation is retried
  three times, with a CRITICAL log line containing the request and provider order
  ids, instead of a single attempt.
- FIXED (sign-out): a provider 401/403 (our key or account problem) is now a 503,
  not a 401. The app treats 401 as an expired session.
- FIXED (leaks): raw RPC names and provider payloads are no longer returned to the
  client. Unexpected errors return a generic message.
- VALIDATION: strict UUID for request ids; country and service codes restricted to
  `[a-z0-9_-]`; rent hours limited to 1–2160 whole hours.

## five-sim-push
- FIXED (privacy): the lock-screen notification no longer shows the customer's phone number.
- FIXED: the cron secret is compared in constant time.
- FIXED: FCM sends have a 10-second timeout and failures are logged.

## sham-auto-webhook (critical functional bug)
- FIXED: the function called `sham_auto_match_and_approve` without `p_reference_code`,
  which the database requires. Every notification failed. It now extracts `NO-XXXX`
  from the text and passes it.
- FIXED: tries each amount found in the notification (max 5). The database requires
  reference + amount + currency to match, so a wrong amount has no effect.
- FIXED: business outcomes return 200 so the forwarder does not retry. Only errors return 500.
- FIXED: no internal error text is returned. Malformed JSON returns 400.
- Config: `verify_jwt = false` (the forwarder has no user session; the secret is the auth).

## verify-binance-deposit
- FIXED: malformed JSON returns 400 instead of 500.
- FIXED: the Binance call has a 15-second timeout.
- FIXED: strict UUID validation for `request_id`.
- Unchanged by design: credits the stored request amount. The database checks it
  against the request, and the Binance match is already exact to 1e-8.

## Known limits (not fixed here)
- `five-sim-push` never removes stale FCM tokens (UNREGISTERED). Pruning needs a
  DB RPC to delete from `virtual_number_fcm_tokens`. Add it in a Stage 1 addendum.
- A notification claim is recorded before the FCM send. If the send fails, that
  code is not re-notified; the user still sees it in the app.
- No per-user rate limiting on `poll` or `verify-binance-deposit`. Each call makes an
  upstream request. Add a DB-backed cooldown if abuse appears.
- If linking a 5SIM order fails all three retries, the number exists at 5SIM and the
  reservation stays open. Support must reconcile it from the CRITICAL log line.
- `telnyx-voice` was not in the zip and was not audited.
