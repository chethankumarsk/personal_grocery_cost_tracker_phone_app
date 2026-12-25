# Grocery Ledger

A small, offline-first Android app for tracking grocery spending in INR. The home screen is a calendar; each day holds item entries, and the selected day shows day, week, and month totals. Item names autocomplete from previous purchases, including the last price paid.

- **Package:** `dev.groceryledger`
- **Version:** 1.9.1 (versionCode 18)
- **Platform:** Android 8.0+ (minSdk 26), compile/target SDK 36
- **UI:** Kotlin + Jetpack Compose + Material 3
- **Storage:** Room (schema v6) + DataStore, entirely on-device
- **Requirements:** [REQUIREMENTS.md](REQUIREMENTS.md)
- **LLM/developer handoff:** [AGENTS.md](AGENTS.md), [docs/KNOWLEDGE_GRAPH.md](docs/KNOWLEDGE_GRAPH.md)
- **Release process:** [docs/RELEASING.md](docs/RELEASING.md)

## Status

The v1 feature set, categories with Settings management, category filtering, clickable monthly category totals with percentage share, recent-item chips, per-item price history (Total / per-unit mode and axis labels), global item search, an optional monthly budget, optional quantity/unit pricing, an editable shopping list with autocomplete and auto-filled last paid prices, a home-screen widget with Add item and Scan bill buttons, static launcher shortcuts, an opt-in **Bill & Blinkit Order Scanner**, offline **Quick-list / Voice** multi-item entry with opt-in **Speak with Gemini Live** dictation (auto-parsing with AI on stop), and **learned item aliases** are implemented in 1.9.1 (see [CHANGELOG.md](CHANGELOG.md)). 236 JVM tests across 35 suites (34 test files), 11 instrumentation tests, and 10 black-box emulator tests across 3 suites pass, lint reports 0 errors (29 warnings), CI runs tests and lint on push/PR to `main`, and the signed R8-shrunk release APK builds (~1.95 MB). Manual QA on a physical phone is still recommended before daily use.

**New in 1.9.1 / 1.9.0:**

- **Speak with Gemini Live (`gemini-transcribe-live-1`) with auto-parse** — opt-in, in-app live voice dictation inside **Quick list / Voice** over `v1beta` `BidiGenerateContent` WebSocket in `SMART` mode with zero new Gradle dependencies, automatic catalog `customVocabulary` biasing (up to 100 items), `sourceText` draft seeding, live **Hearing…** interim preview, 9-minute graceful auto-stop, in-RAM 16 kHz PCM capture (`RECORD_AUDIO` requested only on tap; offline Quick-list typing and keyboard mic still work without an API key), automatic **Parse with AI** straight into **Review** when dictation stops, and inline error recovery that preserves dictated text if AI parsing fails.

**Also from 1.8.0 (Room schema v6):**

- **Quick-list / Voice multi-item entry** — offline `QuickListParser` plus optional Gemini `extractFromText` into the existing `BillScanScreen` Review UI; works without an API key, and keyboard mic dictation requires no extra permissions.
- **Learned item aliases & bill review helpers** — additive Room `MIGRATION_5_6` (`item_aliases` table, `ItemAliasRepository` / `OfflineItemAliasRepository`), automatic alias rewrite and catalog category inheritance in `BillScanNormalizer`, automatic alias learning when saving reviewed bills, learned-name count and **Clear learned names** in Settings (also cleared by **Delete all data**), **Select all / Unselect all** and bulk **Set category** on Bill Review, and a **Try again** button on failed scans.
- **Widget, launcher shortcuts & shopping list prices** — **Scan bill** shortcut button on the home-screen widget, static launcher shortcuts (**Scan bill**, **Add item**, **Shopping list** in `res/xml/shortcuts.xml` wired through `MainActivity` → `GroceryLedgerApp`), and shopping list auto-filled last paid catalog prices (`ExpenseRepository.latestPriceFor`, auto-fill on add and check-off, muted `"Tap to add price"` hint, and checked priced count + total on **Add checked**).

## Features

- Month calendar with per-day totals, horizontal month swipe, today/selected highlighting, and a compact dot indicator at large font scales (with the full INR amount preserved for accessibility).
- Day sheet listing items, item count, and exact total.
- Add, edit, and delete entries, with a 5-second undo snackbar.
- Day, week (Mon–Sun by default), and month totals for the selected date.
- Autocomplete after two characters, ranked by prefix, word-start, contains, then usage/recency.
- Last price/date shown per suggestion, plus the unit price (e.g. ₹40/kg) when that purchase recorded a quantity; the chip fills the name, price, category, and last quantity/unit together.
- Up to five recent-item chips on a new entry: one tap restores the name, last price, last category, and last quantity/unit.
- Per-item **price history** from the day sheet, edit form, or global search: latest and previous price, change amount and percentage, average/low/high, **Total / Per kg|L|piece** toggle when unit-priced entries exist, a trend chart with min/max price and date axis labels, and every purchase (tap one to edit it).
- Global **item search** from the calendar top bar across the full item catalog, jumping straight to price history.
- **Category filter** under the summary: day, week, month, calendar cells and the day sheet narrow to one category.
- Optional **monthly budget** in Settings, with a progress card showing spend, remaining, or over-budget.
- Optional **quantity and unit** (kg, g, L, ml, piece) per entry, with a derived ₹/kg, ₹/L or ₹/piece shown in the editor, day sheet and price history.
- **Shopping list** for items to buy: editable items with catalog autocomplete chips, check them off, clear with confirmation, and **Add checked to today** turns priced items into entries (inheriting each item's latest category) and removes them atomically. Auto-fills last paid catalog price on add (when amount is blank) and check-off (when unpriced), shows a muted `"Tap to add price"` hint on unpriced rows, and displays the checked priced count and total on the **Add checked** button.
- **Home-screen widget & launcher shortcuts** with today's total, light/dark green palette styling, **Add item** and **Scan bill** buttons, plus static app-icon launcher shortcuts (**Scan bill**, **Add item**, **Shopping list**).
- "Save & add another" for entering a whole shopping trip quickly (refocuses the item name field).
- Settings for week start (Monday/Sunday) and theme (system/light/dark).
- CSV export and duplicate-safe import, including versioned backups (bounded 25 MB streaming read and safe overwrite truncation).
- Categories per entry: presets plus your own, optional with `Uncategorized` as the default, shown in the day sheet.
- Category management in Settings: rename a category (entries follow) or delete it (entries move to Uncategorized), with confirmation.
- Collapsible **By category** monthly totals under the Day/Week/Month summary, including Uncategorized, with percentage share and tap-to-filter rows.
- Manual "Check for updates" against GitHub Releases, with version comparison, HTTPS/trusted GitHub host validation, and stale cache cleanup on startup.
- In-app **Download and install** (checksum + signing-key verified, Android's installer confirms) or **Open release page** as the browser fallback.
- **Bill & Blinkit order scanner *(opt-in)*.** Share PDFs or screenshots from Blinkit, Zepto, Instamart, DMart, or any gallery app via the Android **Share Sheet**, or tap the **Scan bill** FAB to take a photo batch or pick multiple images/PDFs. Uses your own Gemini API key (`store: false`, `gemini-helium` or `gemini-3.5-flash-lite`) to extract items, Indian/ISO dates, and quantities while ignoring delivery/handling/surge/tip fees; Review flags possible duplicates and total mismatches before saving atomically. Temp photos are deleted immediately after processing and swept on startup; the key is encrypted via Android Keystore (`gemini_key.enc`) and excluded from backups. Also includes **Quick list / Voice** multi-item entry: offline text parsing (`QuickListParser`) works without an API key, and when a Gemini API key is configured it unlocks built-in **Speak with Gemini Live** dictation powered by `gemini-transcribe-live-1` (`SMART` mode with catalog vocabulary biasing, `sourceText` seeding, live interim preview, and in-RAM 16 kHz PCM capture — never saved to disk) plus optional **Parse with AI** (`extractFromText`), **learned item aliases** (rewrites known bill spellings, inherits catalog category, learns renames on save, and exposes count + **Clear learned names** in Settings), bulk Review helpers (**Select all / Unselect all**, bulk **Set category**), and a **Try again** button on failed scans.
- No accounts, ads, or analytics. Network is used only when you check for/download an update, test your Gemini key, dictate with Gemini Live, or scan a bill you choose to send.

## Project layout

```
app/src/main/java/dev/groceryledger/
├── data/
│   ├── local/        Room v6 entities (incl. item_aliases), DAOs, database, repositories
│   ├── csv/          CSV writer/parser, import models
│   ├── backup/       File picker export/import manager (25 MB cap, "wt" overwrite)
│   ├── scan/         GeminiBillScanner (incl. extractFromText), GeminiBillJson, GeminiLiveTranscriber, LiveWebSocketClient, AndroidVoiceAudioCapture, GeminiKeyStore, BillMediaPreprocessor
│   ├── update/       GitHub release check, APK download/verify/install, version comparison
│   └── settings/     DataStore preferences (incl. scan_model)
├── domain/
│   ├── budget/       Monthly budget progress maths
│   ├── date/         Day/week/month ranges and date labels
│   ├── history/      Price history stats, unit-price history, chart sampling
│   ├── model/        Expense, totals, suggestions, categories, units, shopping item, settings
│   ├── money/        INR parsing/formatting (incl. ₹1L/₹1Cr compact) and paise arithmetic
│   ├── repository/   Expense, shopping-list, settings, and item-alias repository interfaces
│   ├── scan/         Bill scan models, BillScanner & LiveTranscriber interfaces, BillScanNormalizer, QuickListParser
│   ├── shopping/     Transactional shopping-list-to-entry converter
│   ├── suggestion/   Pure suggestion ranking
│   └── time/         Injectable date provider
├── ui/
│   ├── calendar/     Calendar grid (month swipe), summary card, category breakdown, day sheet
│   ├── entry/        Add/edit entry sheet and date picker
│   ├── history/      Price history sheet (Total / per-unit mode, axis labels)
│   ├── scan/         BillScanScreen (incl. Quick list & Try again), BillReviewComponents (incl. bulk helpers)
│   ├── search/       Global item search screen
│   ├── settings/     Settings screen (incl. learned names), SettingsDialogs, UpdateDialogs
│   ├── shopping/     Editable shopping list screen with autocomplete & auto-filled catalog prices
│   ├── theme/        Material 3 theme
│   ├── GroceryLedgerApp.kt / MainViewModel.kt
│   └── UpdateCoordinator.kt / BackupCoordinator.kt / ScanCoordinator.kt / UiText.kt / UiModels.kt
├── widget/           Home-screen widget provider (Add item + Scan bill)
├── AppContainer.kt
├── GroceryLedgerApplication.kt
└── MainActivity.kt   Share Sheet + static launcher shortcuts (res/xml/shortcuts.xml)
```

Business rules (money, date ranges, ranking) are pure Kotlin and unit tested. The UI does not touch Room directly; it talks to `MainViewModel`, which uses repository interfaces.

More detail: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Build

Prerequisites:

- JDK 17 or newer (JDK 21 is installed locally at `C:\Users\Administrator\toolchains\jdk-21.0.12.1+1`).
- Android SDK platform 36 and build-tools 36.0.0 (`local.properties` points at the SDK on this machine).
- Android Studio is optional; the Gradle wrapper is committed.

On Windows PowerShell:

```powershell
$env:JAVA_HOME = "C:\Users\Administrator\toolchains\jdk-21.0.12.1+1"
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :app:assembleRelease
```

Outputs:

- Debug: `app/build/outputs/apk/debug/app-debug.apk` (package suffix `.debug`, so it can coexist with release builds).
- Release: `app/build/outputs/apk/release/app-release.apk` (package `dev.groceryledger`; R8 minification and resource shrinking enabled, ~1.95 MB).
- A convenient signed copy of the published 1.9.1 release (R8-shrunk, ~1.95 MB) is also placed at `dist/GroceryLedger-1.9.1-release.apk`, with its checksum in `dist/README.txt` and `dist/GroceryLedger-1.9.1-release.apk.sha256`.

Install on a connected phone with USB debugging:

```powershell
adb install -r app/build/outputs/apk/release/app-release.apk
```

**Play Protect note:** this app is sideloaded and can install its own updates, so Android may show a warning even for a genuine build. See [Play Protect and sideload warnings](#play-protect-and-sideload-warnings) for verification steps before installing.

## Play Protect and sideload warnings

Grocery Ledger is distributed as a signed APK on GitHub, not through Google Play. Google Play Protect may show **“App may be harmful”**, **“Unsafe app blocked”**, or a generic scan warning when installing it. That is a reputation/sideload heuristic, not a malware verdict. It happens because:

- the app is not distributed or Play-signed by Google Play;
- the signing certificate is new and has little install history;
- the app requests `REQUEST_INSTALL_PACKAGES` so it can install its own updates. Self-updating apps are treated as higher risk by Play Protect, even when every update is verified.

The app has no analytics, ads, accounts, or app server. Spending data stays on-device, and network use is limited to the GitHub update check/download you start or an opt-in bill scan / manual API-key test using your own Gemini key. In-app installation is optional; **Open release page** remains available if you prefer not to grant install permission.

### Verify the APK before installing

Download only from this repository’s **Releases** page, never from a mirror, forwarded file, or messaging app. From 1.3.1 onward, release assets include the APK and a matching `.sha256` file.

PowerShell:

```powershell
Get-FileHash .\GroceryLedger-1.9.1-release.apk -Algorithm SHA256
```

Linux/macOS:

```bash
sha256sum -c GroceryLedger-1.9.1-release.apk.sha256
```

Verify the signing certificate (the path to `apksigner` depends on your Android SDK):

```powershell
apksigner verify --print-certs .\GroceryLedger-1.9.1-release.apk
```

The signing certificate SHA-256 is stable across releases:

```text
2d05264a172287b9f2eb022fe30c7cc30ab3c813ace9e8dfc524d49a0ffbf90f
```

Use the `.sha256` file attached to the release you downloaded; it is the authoritative checksum for that APK. Rebuilding the same version can change the APK hash, so do not compare against a hash copied from the README or release notes of another build.

The package must be `dev.groceryledger` with versionCode `18` and versionName `1.9.1`. If the hash or certificate does not match, stop and re-download from the Releases page.

### If Play Protect warns or blocks the install

1. Tap **More details** → **Install anyway** if that option is shown.
2. If the install is blocked with no bypass, temporarily open **Play Store → profile → Play Protect → gear → Scan apps with Play Protect**, turn scanning off, install, then turn it back on and run a scan.
3. On Android 13+, if **Install unknown apps** is greyed out for Grocery Ledger, open **Settings → Apps → Grocery Ledger → ⋮ → Allow restricted settings**, then retry.
4. After installing, re-enable Play Protect. Do not leave it disabled permanently.

There is no per-app allowlist, so Play Protect may warn again after an in-app update. The hash and certificate checks above are the reliable way to confirm that a build came from this project.

## Signing and updates

The release signing key was created before any real install:

- Keystore: `C:\Users\Administrator\.groceryledger\groceryledger-release.jks`
- Credentials and backup notes: `C:\Users\Administrator\.groceryledger\README.txt`
- The project reads `keystore.properties` (gitignored) which points at that keystore.

**Back up the keystore and credentials.** Losing them prevents installing updates over the existing app; the only recovery is uninstalling (and restoring data from a CSV backup). Do not commit the keystore or `keystore.properties`.

Installing the release APK over a previous release works as long as:

1. the `applicationId` stays `dev.groceryledger`,
2. the signing key stays the same, and
3. `versionCode` increases.

Debug APKs use `dev.groceryledger.debug` and a debug key; they are for development only. Use a release APK for real data so later releases can update in place.

## Update checks

The app can check for updates from **Settings → Check for updates**.

- Source: the public repository's GitHub Releases (`releases/latest`), not raw Git tags.
- A release tag must look like `v1.9.1`; the app compares it numerically with its installed version.
- The dialog shows the latest version and release notes, with two choices:
  - **Download and install** downloads the APK asset into the app cache, verifies its size and GitHub's SHA-256 digest (when present), then verifies the package name, a higher `versionCode`, and that it is signed with the same key as the installed app. Android's package installer then shows its own confirmation. The first time, Android asks you to allow installs from Grocery Ledger.
  - **Open release page** is the previous browser flow: open the GitHub release and install the signed APK yourself. It remains available when a release has no APK asset or the in-app path fails.
- The app never installs silently and never updates itself in the background.
- Checks are manual only. No background polling and no analytics.
- The latest published release is `v1.9.1`. Older builds must be updated manually once; from 1.4.0 or later, **Download and install** works end to end.
- Publish the APK as a GitHub release asset; GitHub supplies the SHA-256 digest used for verification. See [docs/RELEASING.md](docs/RELEASING.md).

The app requests `INTERNET` for the update check/download and `REQUEST_INSTALL_PACKAGES` solely so the in-app path can hand a verified APK to Android's installer.

## Data, backup, and privacy

- Data is stored in a local Room database and DataStore preferences.
- The app works offline for all core features. Outbound requests happen only for: (a) the manual GitHub update check and update download you explicitly start (sending no spending data), or (b) the opt-in **Bill scanning (AI)** and **Gemini Live voice** features when you explicitly scan a bill/PDF (`POST generativelanguage.googleapis.com/v1/interactions` with `store: false`), start live dictation (`wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent` with `models/gemini-transcribe-live-1`, streaming 16 kHz PCM purely in RAM with `RECORD_AUDIO` requested only on tap), or tap **Test key** (`GET /v1/models/gemini-helium`), using your own Gemini API key.
- Android Auto Backup is enabled; if system backup is enabled, Android may copy app data to the user's Google account. This is disclosed in Settings → About. `backup_rules.xml` and `data_extraction_rules.xml` allowlist only `database` and `file/datastore/`; the encrypted Gemini key (`gemini_key.enc`) lives outside `datastore/` and is excluded from both cloud backups and device transfers.
- Temporary bill photos/captures live only in `cache/scan_tmp/`, are deleted immediately after extraction or cancellation, and are swept again on app startup.
- CSV export is the explicit backup (truncated safely with `"wt"` mode on overwrite). Import reads with a bounded 25 MB streaming byte cap before UTF-8 decode, merges by `entry_uid`, skips duplicates, and never deletes or overwrites existing entries.
- "Delete all data" clears entries, suggestion history, and learned item names (plus any active category filter and price history state) after confirmation and offers to export first; preferences, categories, and the shopping list are kept.
- Data is never auto-expired.

CSV format (v3):

```csv
format_version,entry_uid,date,item,amount_inr,category,quantity,unit
3,<uuid>,2026-10-29,Milk,60.00,Dairy & Eggs,1.5,L
```

- UTF-8 with BOM, RFC 4180 quoting.
- `format_version` is 3; import accepts v1 (rows become `Uncategorized`), v2 (no quantity), and rejects newer versions with an "update the app" message. Backups from 1.5.2+ cannot be read by older app versions.
- `quantity` and `unit` are optional; unit is one of `kg`, `g`, `L`, `ml`, `piece`. Invalid quantity/unit values are reported per row.
- Import previews new/duplicate/invalid row counts and reports bad lines.

## Tests

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

Instrumented tests (Room migration + APK verifier) need a connected device or emulator:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

Coverage includes **236 JVM tests across 35 suites (34 test files)**, **11 instrumentation tests**, and **10 black-box emulator tests across 3 suites**:

- INR parsing, Indian digit grouping, negative formatting, compact cell formatting (`₹1L` / `₹1Cr` rollover).
- Week/month boundaries, including month/year-crossing weeks.
- Quantity parsing (with overflow guard) and unit-price normalization.
- Suggestion ranking, price-history stats, unit-price history, and chart sampling.
- Monthly budget progress maths and shopping-list conversion.
- CSV round-trip, v1/v2/v3 compatibility, duplicate/version/invalid-row handling.
- Room repository totals, canonical case-insensitive categories, catalog maintenance (single-pass rebuild), delete/restore, idempotent import, and shopping list CRUD.
- Category rename/delete, entry reassignment, and duplicate/reserved name rejection.
- Monthly category totals aggregation, percentage share, and filter toggling.
- Update-version comparison, release-note formatting, GitHub release JSON parsing (HTTPS/host validation, digest/size), APK download checksum/size/cleanup handling, and widget layout.
- Bill scanner (`BillScanNormalizerTest`, `GeminiBillScannerTest`, `GeminiKeyStoreTest`, `BillMediaPreprocessorTest`, `BillScanUiTest`): strict ISO/Indian date parsing, future clamping, fee-line stripping, duplicate detection, `store: false` request/response JSON with local HTTP server, AES-GCM keystore persistence/zeroing/corrupt-file cleanup, PDF `%PDF-` / size caps and temp-file containment, and full source-picker/batch/review/edit/discard/error UI flows.
- Robolectric/Compose tests for activity launch (plus Settings AI scan section, model chip toggle, and API key dialog validation), calendar & month swipe (plus Scan bill FAB), item search, settings/budget dialog, add/edit sheet & refocus, price history Total/per-unit toggle & axis labels, editable shopping list & autocomplete, and large-font layouts.
- Room migrations (instrumentation): `1→2`, `2→3`, `3→4`, `4→5`, `5→6`, `1→5`, and chained `1→6` preserve existing data, seed presets, add composite indices, backfill catalog metadata, and add the `item_aliases` table (`app/schemas/.../6.json`).
- Quick-list, Gemini Live transcription & learned aliases (`QuickListParserTest`, `GeminiLiveTranscriberTest`, `ItemAliasRepositoryTest`, plus expanded live-voice/alias/bulk/quick-list/shortcut/widget/shopping-price tests).
- APK verifier (instrumentation): accepts a correctly signed newer APK and rejects same-version, wrong-package, and non-APK files.
- Black-box AVD automation (`grocery_ledger_avd_aehd_automation`): 10 UiAutomator tests across 3 suites (`AppSmokeTest`, `AddEntrySheetTest`, `FeatureFlowsTest`).

CI (`.github/workflows/ci.yml`) runs `:app:testDebugUnitTest` and `:app:lintDebug` on every push and pull request to `main`. Physical-device performance and visual QA remain open.

## Updating this app

1. Update `REQUIREMENTS.md` and add a short ADR for significant decisions.
2. Add database changes as migrations; never use destructive migrations.
3. If the CSV changes, bump `format_version` and keep importing older files.
4. Update `docs/KNOWLEDGE_GRAPH.md` and `docs/knowledge-graph.json` for module/feature changes.
5. Run tests, lint, and the release build.
6. Increase `versionCode`, keep the same signing key and package, then install over the previous release and verify existing data.
7. Publish the APK as a GitHub release tagged `vX.Y.Z`; see [docs/RELEASING.md](docs/RELEASING.md).

For LLM handoff, start with [AGENTS.md](AGENTS.md) and [docs/KNOWLEDGE_GRAPH.md](docs/KNOWLEDGE_GRAPH.md).
