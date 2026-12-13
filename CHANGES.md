# NumberOne: changes applied in this round

## Database (applied to live project rlxcsnposxvsyhwtmgbz, verified by rolled-back tests)
- Admin read policies (is_admin) on telnyx_purchases, bitcall_call_sessions, telnyx_renewal_events, private.virtual_number_activations; SELECT granted to authenticated; admin_profit_ledger now security_invoker.
- Error logs admin policy uses public.is_admin() instead of a hardcoded e-mail.
- submit_guest_support_message: validation (email, 5-2000 chars) and rate limits (5/hour per e-mail, 200/hour global), counted from support_messages.
- wallet_create_deposit_request_v2: enforces app_pricing_config.min_deposit_usd (5 USDT).
- admin_list_wallet_deposits (public + private): now also returns payment_method and paid_amount.
- enqueue_wallet_deposit_fcm: notification unit follows the payment method (SYP / USD / USDT); Sham Cash amounts use paid_amount; credited notifications always show USDT.

## Android
- core/log/AppLog.kt: new redact() (no truncation); sanitize() = redact() + 300-char cut.
- core/diagnostics/AppBlackBox.kt: record(), fatal stack traces and HTTP error text are redacted before Logcat or upload.
- notifications/AppAlertMonitor.kt: admin deposit alert shows SYP / USD / USDT by payment method.
- domain/model/AdminModels.kt: AdminWalletDeposit gains payment_method and paid_amount (ignored safely by older clients).
- core/localization/Translations.kt: English strings for the new alert titles.
- test/.../AppLogTest.kt: tests for redact() and sanitize().

## Edge Functions
- admin-set-user-password: refuses admin targets (including self); writes audit row first and aborts if it fails; removes the audit row if the password update fails.
- telnyx-webhook: token accepted from x-webhook-token or Authorization: Bearer; ?token= kept as deprecated fallback (logs a warning).
- verify-binance-deposit.index.ts: source extracted from the deployed bundle (for the repository only; do not deploy it separately without review).

## Not verified here
- Kotlin was not compiled (no Android SDK in this environment). Run ./gradlew test and a build before release.
- Edge Functions were not deployed. Deploy admin-set-user-password and telnyx-webhook after review.

## Known remaining items
- Sham Cash SYP requests store the SYP amount in requested_amount with currency 'USDT' (the approval path is correct; the stored label is wrong). Changing that needs a data migration and a review of admin screens.
- FLAG_SECURE intentionally not added yet (per decision).
