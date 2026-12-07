# Server-side drafts (NOT deployed, NOT applied)

These files are drafts for review. Nothing here has been run against production or Telnyx.

## Status

| Item | Status |
|---|---|
| FCM token upload on sign-in (AppNavGraph) | Done in app code. Needs a build. |
| FCM onNewToken + pending token (already in PushTokenRegistrar) | Existing code. Unchanged. |
| 20 s no-call timeout for InboundCallService | Done in app code. Needs a build. |
| Stop on `call_ended` push (app side) | Done in app code. Webhook does not send it yet. |
| SIP credentials for +15642228694 | NOT done. Needs TELNYX_API_KEY in this environment and an approved run of `telnyx-provision-sip`. |
| Automatic SIP provisioning in `telnyx-order` for new numbers | NOT done. Proposed below. |
| Inbound billing only after answer | Draft SQL only. Webhook not changed. |
| Call Control hold/transfer so 480 stops happening | NOT done. Needs design and a test number. |

## Why 480 is not fixed yet

The INVITE from Telnyx reaches SIP about 0.3 s after `call.initiated`. The push only wakes the app.
Stage 1 and the SIP credentials fix let the app register and answer when it is already awake.
A sleeping app still needs the call held on Telnyx's side (answer the caller, play ringback,
wait for the app to register, then transfer to `sip:<username>@sip.telnyx.com`). That flow is
not designed or tested here, and the transfer step has not been written.

## Proposed change to telnyx-order (not applied)

After `complete_telnyx_purchase` succeeds, call `telnyx-provision-sip` with the service key and
`{ "number_id": <telnyx_numbers.id> }`. Do this only after testing `telnyx-provision-sip` on
+15642228694.

## Test plan (before any production change)

1. Run `001_inbound_billing_draft.sql` on a branch database, not production.
2. Run `telnyx-provision-sip` for number_id of +15642228694. Check that `get_my_telnyx_sip_credentials` returns a row.
3. Sign in on the test phone with saamabbas83, confirm `private.virtual_number_fcm_tokens` has an updated row for that user_id.
4. Call the number from outside. Confirm the app registers (INVITE is answered, not 480).
5. Confirm a call that is not answered produces no billing row.
