# Number One — Stage 3: Android data, network and SIP layer

Apply: copy the files in `app/` over the repo. Add `supabase/functions/bitcall-sip-session/`
and deploy it. Kotlin was NOT compiled in the audit environment (no Android SDK). Build and
run the unit tests before release.

## URGENT, before any release
1. **Rotate the Bitcall SIP password now.** The previous password was hardcoded in
   `BitcallSipEngine` and is in the git history and in every installed APK. Assume it is public.
2. Set Supabase secrets, then deploy the new function:
   `BITCALL_SIP_USERNAME`, `BITCALL_SIP_PASSWORD`, `BITCALL_SIP_DOMAIN`, `BITCALL_SIP_PORT` (optional).
3. Calls fail until step 2 is done. `SipCredentialsRepository` shows "Calling is unavailable".

## Limit that remains
A single shared carrier login cannot be fully protected inside a client app. The function gives
the password only to signed-in users with balance, which keeps it out of the APK and out of the
repo. A signed-in user can still read it from their own response. The durable fix is one carrier
account per user (or per-call tokens minted by the carrier). Decide this with the carrier.

## Files
- `BitcallSipEngine.kt` (rewritten)
  - No embedded credentials. Credentials are passed to `startCall` per call.
  - SIP-over-TCP messages are framed by Content-Length, so split or merged reads work.
  - Digest auth supports qop=auth and stops after two challenges (was unbounded).
  - Hang-up sends BYE when answered, CANCEL when ringing. Before, the carrier was never told,
    so the call could keep billing on the carrier side.
  - A remote BYE is answered with 200 OK. Before, the far end was left hanging.
  - DTMF is sent as SIP INFO (`application/dtmf-relay`). Before, the keypad did nothing.
  - RTP payload type (PCMU or PCMA) comes from the negotiated answer. Before, μ-law was assumed.
  - Each call has its own session object, so audio threads from an old call cannot run into a new one.
  - A socket closed without BYE now ends the call in the UI instead of leaving it stuck.
- `SipCredentialsRepository.kt` (new): fetches per-call credentials. `toString()` redacts the password.
- `TelnyxCommunicationHub.kt`
  - Obtains credentials before dialing. Failures end the call cleanly.
  - Billing settlement retries up to three times. `charge_bitcall_call` is idempotent per `call_ref`,
    so retries cannot double-charge. Failures are logged. Before, a failed settlement was dropped silently.
  - Wallet balance is decoded with `rpcJson` instead of a regex over raw JSON.
- `SupabaseWalletDataSource.kt`
  - Annual manual orders are refused. `create_order` has no period parameter, so an annual
    selection was priced and recorded as monthly. Fixing this needs a DB change (see below).
  - Only monthly or yearly durations are accepted for wallet purchases.
  - Deposit-settings load failures are logged. Before, they were silently replaced with empty values.
- `supabase/functions/bitcall-sip-session/index.ts` (new): checks the caller's session and balance on
  the server, then returns the carrier login.

## Billing gap (not closed here)
`charge_bitcall_call` trusts the duration and rate the client sends. A modified client can report
0 seconds and make calls for free. The real fix is server-side call accounting: the server records
when a session starts and stops, and computes the charge itself. This needs carrier call records
or the session timestamps, plus a DB change. Plan it with the carrier integration.

## Needs a Stage 1 addendum
- Add a `p_period` parameter to `create_order` so annual manual orders can be priced correctly.
  Until then, annual manual orders are refused by the app.

## Known limits (not fixed)
- Money is held as `Double` in the Kotlin models. The database uses `numeric(20,8)`. For amounts
  of this size the error is small, but a `BigDecimal` migration is the correct long-term fix.
- Top-up creation is not idempotent. A network retry creates a second request with a new unique
  amount. Harmless but noisy. A client idempotency key would fix it.
- `five-sim-push` still does not prune stale FCM tokens (see Stage 2 notes).
- `telnyx-voice-token` and the Telnyx gateway were not in the zip and were not audited.
