# Number One — Stage 4: Android UI, localization and RTL

Apply: copy the files under `app/` over the repo (they are the full current versions of
these files, based on the original upload plus the Stage 1–3 changes). Diff against `main`
first, because this archive was built from the audited copy and not from the latest `main`.
Kotlin was NOT compiled in the audit environment (no Android SDK). Build and run the unit tests.

## What was wrong and is now fixed
1. **About 38% of UI text was Arabic for English users.** 317 strings had no English entry, so
   `tr()` silently returned the Arabic. `Translations.kt` now has an English entry for every one
   of the 819 keys used by `tr()`/`trf()`. Plus one slash-prefixed key (`/شهرياً` → `/month`).
2. **Template inside `tr()`** (`NotificationsScreen`): `tr("… (${vm.unreadCount})")` was
   interpolated before lookup, so it could never match a translation. Now `trf("… ({0})", count)`.
3. **Telnyx country names** were Arabic-only for English users. They now go through `tr()`.
4. **Crash screen button** was Arabic-only. Now `tr()`.
5. **Referral share message** was Arabic-only. Now an English message is used when the app is
   in English, and the Arabic message otherwise.
6. **Referral error mapping was too broad.** `EngagementViewModel.friendlyError` matched on the
   words "new", "day", "hour", "older" and "window". An unrelated server error containing "new"
   could be reported as "the referral window has expired". It now matches specific phrases.
7. **Directional icons.** Send icons in `ReferralsScreen` and `SupportScreen` now use
   `Icons.AutoMirrored.Filled.Send`, so they point the right way in RTL.
8. **Stray leading spaces** in one English value (`"  Assign subscription to user"`) removed.

## Checked and found fine (no change needed)
- Physical left/right alignment: none. The five hits were already `start`/`end`.
- Error text: `AppError` and `ErrorMapper` messages are bilingual (`t(ar, en)`).
- Legal documents: separate Arabic and English texts.
- Password-strength and order-filter labels translate through their getters.
- Back navigation: `BackHandler` on Home returns to the Home tab.
- Raw exception text: `FeedbackViewModel` and `ErrorPresentation` both go through `ErrorMapper`.

## Limits and follow-ups
- **Admin audit notes are stored in Arabic** (for example `اعتماد إيداع USDT يدوي`). They are
  written to the database, so an English admin still sees them in Arabic in the audit log.
  Fix by storing a language-neutral code, not text.
- **Translation map size.** `ENGLISH_TEXT` now has about 920 entries in one `mapOf`. That's
  well within the JVM method limit, but if a future build hits "method too large", split the
  map into several `mapOf` blocks.
- **Scope of this audit.** The UI audit was done by scanning all presentation files for
  localization, error text, icons, alignment and back handling. I did not read every screen
  line by line, and I did not audit the navigation graph in depth. A device pass in both
  languages is still needed.
- `HomeScreen`, `VirtualNumbersScreen`, `WalletScreen`, `TelnyxCommunicationHub` and
  `AdminScreen` were checked by the same scans. Apart from the translation coverage above, no
  defects were found in them.
