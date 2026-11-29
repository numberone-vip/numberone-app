# Number One — Phase 1: dead-code cleanup (no behaviour change)

Base: NumberOne_Full_Source_v172.zip. Apply the files under `app/` over the v172 tree.
Deleted files are listed below and must be removed too. Gradle was NOT run here (no Android SDK).

## Deleted
- domain/usecase/*.kt (9 files) and domain/usecase/wallet/*.kt (3 files): zero references
  outside their own file, no DI framework in the project (no Hilt, Koin, or Dagger in Gradle).
- data/remote/TelnyxVoiceDialer.kt: zero references.
- res/drawable-nodpi/ic_login_logo_img.png, res/drawable-nodpi/app_logo_gold.png,
  res/drawable/ic_vip_crown_bg.xml, res/drawable/ic_vip_crown_fg.xml: no R.* or XML reference.
- In TelnyxGateway.kt: `sendSms()` (client calls `telnyx-send-sms`; no caller) and the
  `TelnyxSendSmsRes` type (used only by `sendSms`).
- In TelnyxCommunicationHub.kt: the private `WalletBalanceRow` class (no references).

## Simplified (same behaviour)
- Settlement: the `else 0.10` fallback is removed. It sat inside a branch that already requires
  `dur > 0`, so it could never run. `billSec` is replaced by `dur`.
- CONNECTED handler: removed `if (elapsedSec < 1) elapsedSec = 1`, which was immediately overwritten.

## Verified
- No remaining references to any deleted symbol.
- Brace and parenthesis balance is correct in every edited file.

## Not in this phase
- The 0.50 USDT fee is not changed here. Phase 2 covers the database fix: the owner auto-approve
  path and the manual approval path must deduct the 0.50 for USD Sham Cash, or they over-credit.
