# Changelog

## 1.9.1 — 25 December 2026

### Auto-Parse After Gemini Live Voice Dictation
- **Automatic AI parsing on stop.** Using **Speak with Gemini Live** in **Quick list / Voice** now automatically calls **Parse with AI** and opens **Review** as soon as transcription finishes (on tapping **Stop & parse with AI**, the 9-minute safety auto-stop, or a normal server close while listening) whenever a non-blank transcript was captured. Stopping with blank text, cancelling while connecting, or dismissing the screen skips parsing cleanly.
- **Preserves transcript on AI parse failure.** If AI parsing fails (rate limit, network blip, etc.), Quick list stays open with your dictated/typed text intact and shows an inline error so you can edit, retry **Parse with AI**, or tap **Review items** offline without re-speaking.
- **Tests, lint & size.** Expands `BillScanUiTest` (+1 test covering blank stop, auto-parse into Review, and transcript preservation on AI parse failure) → **236 JVM tests across 35 suites (34 test files)** (0 failures); `lintDebug` reports **0 errors (29 warnings)**; signed R8 release APK is **~1.95 MB**.

## 1.9.0 — 24 December 2026

### Gemini Live Voice Dictation in Quick List (`gemini-transcribe-live-1`)
- **Speak with Gemini Live.** Adds opt-in, in-app live voice dictation to **Quick list / Voice** powered by `models/gemini-transcribe-live-1` over the Gemini `v1beta` `BidiGenerateContent` WebSocket in `SMART` mode—zero new Gradle dependencies (pure JVM RFC 6455 `LiveWebSocketClient` + Android `AudioRecord` via `AndroidVoiceAudioCapture`).
- **Grocery vocabulary & editing context.** Automatically seeds `customVocabulary` with up to 100 deduplicated item names from your local catalog and passes any existing Quick-list draft as `sourceText` (UTF-8-safe 60,000-byte cap) so spoken additions stay consistent with your grocery names.
- **Live interim preview & safe lifecycle.** Displays a live **Hearing…** interim card while listening, updates the transcript in place under `SMART` mode semantics, auto-stops gracefully at 9 minutes (ahead of the 10-minute API limit), preserves existing draft text if a network/mic error occurs, and cleanly tears down sessions on cancel or navigation.
- **Privacy & offline fallback.** Requests `RECORD_AUDIO` at runtime only when you tap **Speak with Gemini Live**; 16 kHz mono PCM audio streams purely in RAM and is never saved to disk. Offline Quick-list typing and keyboard-mic dictation continue working without a Gemini API key or microphone permission.
- **Tests, lint & size.** Adds `GeminiLiveTranscriberTest` (8 tests covering `SMART` setup JSON, UTF-8 truncation, audio/end wire frames, binary/text/fragmented RFC 6455 loopback server frames, `PING`/`PONG`, HTTP 401/429, and WS 1008 error mapping) and expands `BillScanUiTest` (+2 live-voice lifecycle and mic-permission-denied tests) → **235 JVM tests across 35 suites (34 test files)** (0 failures), **11 connected Android tests** (`GroceryDatabaseMigrationTest` 7/7, `ApkVerifierTest` 4/4); `lintDebug` reports **0 errors (29 warnings)**; signed R8 release APK is **~1.95 MB**.

## 1.8.0 — 24 December 2026

### Quick-list / Voice Entry, Learned Aliases & Shopping Auto-Prices
- **Quick-list / Voice multi-item entry.** Adds offline `QuickListParser` in `domain/scan` to parse pasted or dictated multi-item grocery notes (lines, semicolons, commas preserving thousands separators, bullets/numbering, leading/trailing INR prices, numeric and `half`/`quarter` word quantities + units) straight into the existing `BillScanScreen` Review UI—works without a Gemini API key, and keyboard mic dictation requires no extra permissions. When a key is configured, optional **Parse with AI** calls `BillScanner.extractFromText` (`POST /v1/interactions`, `store: false`).
- **Learned item aliases (Room schema v6).** Adds the device-only `item_aliases` table (`MIGRATION_5_6`, `app/schemas/.../6.json`, `ItemAliasRepository` / `OfflineItemAliasRepository`). `BillScanNormalizer` rewrites matching raw names to the learned canonical name (showing `"Matched from …"` in Review) and inherits non-`Uncategorized` catalog categories. Saving a reviewed bill automatically learns renamed selected items. **Settings → Bill scanning (AI)** displays the learned-name count and **Clear learned names**; **Delete all data** also clears learned names.
- **Review bulk helpers & retry.** Each bill card in Review adds **Select all / Unselect all** and bulk **Set category** (`BulkCategoryPickerDialog`), and failed scans show a **Try again** button returning to the source picker.
- **Widget Scan bill & static launcher shortcuts.** Adds a **Scan bill** shortcut button on the home-screen widget (`ACTION_OPEN_BILL_SCAN`) and three static app-icon launcher shortcuts (`res/xml/shortcuts.xml`: **Scan bill**, **Add item**, **Shopping list**) routed through `MainActivity` → `GroceryLedgerApp` (clearing actions/extras once consumed).
- **Shopping list auto-filled catalog prices.** Adding an item with a blank amount or checking off an unpriced item auto-fills its last paid catalog price (`ExpenseRepository.latestPriceFor`), unpriced rows show a muted `"Tap to add price"` hint, and the **Add checked** button shows the checked priced item count and total.
- **Tests, lint & size.** Adds `QuickListParserTest` and `ItemAliasRepositoryTest`, plus expanded alias/bulk/quick-list/shortcut/widget/shopping-price tests → **225 JVM tests across 34 suites (33 test files)** (0 failures, deterministic across reruns), **11 connected Android tests** (`GroceryDatabaseMigrationTest` 7/7 incl. `5→6` and `1→6`, `ApkVerifierTest` 4/4); `lintDebug` reports **0 errors (29 warnings)** with `UnusedResources` clean; signed R8 release APK is **~1.93 MB**.

## 1.7.0 — 23 December 2026

### Bill & Blinkit Order Scanner (opt-in AI)
- **Share Sheet & batch capture.** Share PDFs or screenshots directly from Blinkit, Zepto, Instamart, DMart, or any gallery/files app via Android `ACTION_SEND` / `ACTION_SEND_MULTIPLE` (`singleTop`, `image/*` and `application/pdf`). Also reachable from the stacked **Scan bill** FAB on the calendar for batch camera capture or multi-file picking (`OpenMultipleDocuments`).
- **Gemini extraction (`v1/interactions`).** Sends media only when the user initiates a scan to `POST https://generativelanguage.googleapis.com/v1/interactions` with `store: false`, using a selectable model (`gemini-helium` default or `gemini-3.5-flash-lite`) and the user's own API key. `GET /v1/models/gemini-helium` runs only on manual **Test key**. Zero new Gradle dependencies, no analytics, and no background sync.
- **Date parsing & fee filtering.** Pure Kotlin `BillScanNormalizer` parses ISO and Indian date formats (`DD/MM/YYYY`, `DD MMM YYYY`, etc.) with strict validation, defaults missing dates to today and clamps future dates, and ignores delivery, handling, surge, rain, small-cart, packaging, platform, convenience, tip, donation, tax, subtotal, and grand-total fee lines (with an ignored-fees note).
- **Review & atomic batch save.** `BillScanScreen` / `BillReviewComponents` show store name, editable date capped at today, ignored-fees note, printed-total mismatch warning, unit-price metadata, possible-duplicate badges (pre-deselected when matching existing entries on that date), inline item edit/add/remove, partial-batch warning, discard confirmation, and atomic transactional `addBatch` save.
- **Zero-storage temp cleanup.** Camera photos and uploads stay strictly in `cache/scan_tmp/`, scaled/EXIF-rotated to ≤ 2048 px JPEG (4 MB cap) or `%PDF-`-verified PDF (10 MB cap), deleted immediately in `finally`/`NonCancellable` blocks after scanning/cancelling, and swept on app startup.
- **Encrypted BYO API key & Settings.** **Settings → Bill scanning (AI)** stores the user's API key encrypted with Android Keystore AES-256-GCM (`gemini_key.enc`, outside the `datastore/` backup allowlist so cloud backups and device transfers never include it), supports masked display, **Test key**, **Remove key**, and extraction model selection (`scan_model` in DataStore).
- **Tests, lint & size.** Adds **42 new unit and Compose tests** across 5 new suites (`BillMediaPreprocessorTest`, `BillScanNormalizerTest`, `BillScanUiTest`, `GeminiBillScannerTest`, `GeminiKeyStoreTest`) and 3 existing suites (`OfflineExpenseRepositoryTest` +3, `MainActivityTest` +2, `CalendarUiTest` +1) → **194 JVM tests across 32 suites** (0 failures); `lintDebug` reports **0 errors (28 warnings)**; R8 release APK is **~1.90 MB** (`+107 KB` over 1.6.0).

## 1.6.0 — 23 December 2026

### Features & UX
- **Global item search (`ItemSearchScreen`).** New top-bar Search button on the calendar searches the item catalog, shows non-Uncategorized category, last price (with unit price when recorded), and purchase count, and opens `PriceHistorySheet` directly. Closing history returns to search with the query intact; editing an entry switches to Calendar so the editor renders cleanly.
- **Unit-price history and chart axis labels.** `PriceHistorySheet` adds a **Total / Per kg|L|piece** toggle whenever unit-priced entries exist (`UnitPriceHistory`), plus Compose min/max Y-axis price and oldest/newest X-axis date labels around the trend chart (with fixed chart height and centered flat lines).
- **Editable shopping list with autocomplete.** Tapping a shopping-list row edits its name and optional amount (`ShoppingListRepository.updateItem`); typing 2+ characters shows catalog autocomplete chips that fill name and last price; **Clear** now confirms before deleting items.
- **Interactive category breakdown.** **By category** rows display each category's percentage share of the unfiltered monthly total and toggle the active category filter when tapped.
- **Calendar & entry polish.** Adds horizontal month swipe on `MonthGrid`, switches `DayCell` to a dot indicator at large font scales (`>= 1.5f`) while keeping the full INR accessibility description, refocuses the item name field on **Save & add another**, restores category and quantity/unit in `applySuggestion` and `useRecentItem` (clearing stale quantity when absent), checks quantity/category/date in `EditorUiState.isDirty` for add mode, uses a decimal keyboard for the monthly budget input, and sets `usePlatformDefaultWidth = false` on text-field `AlertDialog`s to avoid Compose + Robolectric dialog idling loops.

### Data, updater & widget
- **Room schema v5.** Adds composite indices on `expenses(name_normalized, expense_date, created_at, id)` and `expenses(expense_date, category)`, plus `last_category`, `last_quantity_milli`, and `last_unit` on `item_catalog` to eliminate correlated subqueries. Additive `MIGRATION_4_5` backfills catalog metadata from the latest entry (defaulting orphans to `Uncategorized`); `5.json` schema exported.
- **Domain, repository & CSV hardening.** `Money.formatCompact` rolls over cleanly to `₹1L` / `₹1Cr` and `Money.format` safely formats negative values (including `Long.MIN_VALUE`); `Quantities.parse` guards multiplication overflow; add/update/restore/import canonicalize categories case-insensitively with `Locale.ROOT` and enforce `amountPaise > 0L`; `restore` and `importAll` use idempotent `insertIgnore` / `insertAllIgnore`; `rebuildCatalog()` runs in a single pass via `upsertAll`; `ShoppingListConverter` runs in a transaction and inherits each item's latest category; `deleteAllData` clears the active category filter and price history state while keeping categories and the shopping list. `CsvBackupManager` uses `"wt"` truncation on SAF overwrite and a bounded 25 MB streaming byte read before UTF-8 decode (CSV `format_version` remains **3**).
- **Updater & widget hardening.** `GitHubUpdateChecker` enforces HTTPS and trusted GitHub hosts (`github.com`, `*.github.com`, `*.githubusercontent.com`) with safe fallbacks. `ApkDownloader` falls back to `expectedSizeBytes` for progress, cleans up target files on copy failure, and runs `cleanupStaleUpdates` on a daemon thread at startup (`GroceryLedgerApplication`). `ApkVerifier` adds null-safe API 28+ signing checks (and API 33+ `PackageInfoFlags.of`) with strict rotation/multi-signer validation. `GroceryWidgetProvider` finishes `pendingResult` inside `try/finally` and uses light/dark green palette resources instead of hardcoded purple colors.

### Architecture, build & CI
- Extracted `UpdateCoordinator` and `BackupCoordinator` from `MainViewModel`, and `SettingsDialogs` and `UpdateDialogs` from `SettingsScreen`.
- Replaced boolean screen flags with typed `AppScreen` navigation (`Calendar`, `ShoppingList`, `Settings`, `Search`), shared `navigateBackToCalendar()`, and `testTagsAsResourceId = true` on the root `Surface`.
- Enabled R8 minification and resource shrinking for release builds (`~1.79 MB`, down from `~7.80 MB`), with a ProGuard keep rule for `GroceryWidgetProvider`.
- Added `.github/workflows/ci.yml` running `:app:testDebugUnitTest` and `:app:lintDebug` on push and pull requests to `main`.

### Tests & quality
- **152 JVM tests across 27 suites** (0 failures), **9 instrumentation tests** (`GroceryDatabaseMigrationTest` covering `1→2`, `2→3`, `3→4`, `4→5`, and chained `1→5`, plus `ApkVerifierTest`), and **10 black-box AVD tests across 3 suites**.
- Android Lint: **0 errors** (26 warnings).

## 1.5.2 — 22 November 2026

- Fixes the **Use ₹…** chip in the autocomplete list: it now fills the full item name as well as the price, instead of leaving the half-typed text in the name field.
- The **Previous items** list now shows the last unit price too (e.g. `· ₹40/kg`) when that purchase recorded a quantity and unit; items without a quantity look the same as before.
- Adds regression tests for both behaviours, and makes the day-sheet UI tests tap by semantics so they no longer depend on where the floating **Add item** button sits that month (120 JVM tests total).

## 1.5.1 — 3 November 2026

- Fixes the budget card at 200% font: the amount used to sit on top of "Monthly budget"; it now moves below the month instead of colliding.
- Fixes the shopping list at 200% font: the item and amount fields stack so "Amount" no longer breaks mid-word.
- The month title in the calendar can use two lines, so large fonts show "November 2026" instead of "November…".
- The update dialog shows GitHub release notes as readable plain text instead of raw Markdown (`**`, backticks, `---`).
- Adds layout regression tests for both large-font cases and tests for the notes formatter (116 JVM tests total).

## 1.5.0 — 3 November 2026

- **Category filter.** Chips under the Day/Week/Month summary narrow the totals, the calendar day amounts and the day sheet to one category, including `Uncategorized`. Renaming or deleting the active category keeps the filter valid.
- **Monthly budget.** Settings gains an optional budget; the calendar shows a progress card with spend, remaining, and an over-budget amount. It is a device setting and is not part of CSV backups.
- **Unit price.** Entries can record an optional quantity and unit (kg, g, L, ml, piece). The editor previews ₹/kg, ₹/L or ₹/piece, and the day sheet and price history show it. Quantities use thousandths, so no floating point enters the data.
- Database schema v3 adds nullable `quantity_milli` and `unit` columns with an additive migration; existing entries keep no quantity.
- Database schema v4 adds a device-only `shopping_items` table (additive migration). The shopping list is never part of CSV backups.
- CSV `format_version` is now 3 with `quantity` and `unit` columns. v1/v2 backups still import; invalid quantity/unit rows are reported individually. Backups from this version cannot be read by older app versions.
- **Shopping list.** A new top-bar screen holds items to buy with optional amounts; check them off and **Add checked to today** creates entries and removes those items. It is device-only and not exported.
- **Home-screen widget.** Shows today's total and opens the add form in one tap; it refreshes when the app is left and every 30 minutes.
- Adds unit tests for the shopping list, its conversion and the widget layout, plus Compose coverage for the list screen (109 JVM tests total).

## 1.4.0 — 3 November 2026

- **Per-item price history.** Tap the history icon on a day-sheet row, or **Price history** while editing an entry, to see every recorded purchase of that item.
- The sheet shows the latest price and the change versus the previous purchase (amount and percentage), plus average, low, high and purchase count, a trend chart, and the full list of purchases.
- Tapping a purchase opens it in the editor; edits and deletes refresh the history immediately.
- **Quick-add recent items.** The add form now shows up to five chips for the items you bought most recently. Tapping one fills the name, last price and last category, so a repeat purchase is a single tap plus Save.
- The chips disappear as soon as you start typing and only appear on a new entry, so editing an existing one is unchanged.
- Adds price-history calculator, repository and Compose tests, plus chip coverage (81 JVM tests total).

## 1.3.2 — 31 October 2026

- **Monthly category totals.** A new collapsible **By category** card under the Day/Week/Month summary shows every category's total and item count for the selected month.
- `Uncategorized` is included and labelled consistently, so the category totals add up to the month total.
- Categories are ordered by spend, highest first.
- Adds repository and Compose tests for the breakdown (60 JVM tests total).

## 1.3.1 — 30 October 2026

- **Manage categories in Settings.** Every category can now be renamed or deleted from a new Categories section.
- Renaming a category updates all entries that use it; names are still trimmed, case-insensitively unique, at most 40 characters, and cannot be `Uncategorized`.
- Deleting a category asks for confirmation and moves its entries to `Uncategorized`. `Uncategorized` itself is virtual and cannot be renamed or deleted.
- Adds four repository tests for category rename/delete, including duplicate/reserved names and entry reassignment (58 JVM tests total).

## 1.3.0 — 30 October 2026

- **In-app updates.** The update dialog now offers **Download and install** as well as the existing **Open release page** browser flow. Nothing installs silently: Android's installer shows its own confirmation.
- The APK is checked against GitHub's published size and SHA-256 digest, then verified to be the same package, a higher `versionCode`, and signed with the same key as the installed app before it is handed to Android. Failed verification discards the file.
- Adds `REQUEST_INSTALL_PACKAGES` and a cache-only `FileProvider`; Android may ask once for permission to install unknown apps. Downloads happen only after you tap the button, use a 100 MB cap, and are cleaned up on failure or cancellation.
- Adds the Room v1→v2 migration instrumentation test (entries preserved, presets seeded) and APK verifier instrumentation tests (package/version/signature acceptance and rejection).
- Network use is unchanged otherwise: no background checks, analytics, or app server.

## 1.2.0 — 30 October 2026

- **Categories for entries.** Every entry now carries a category: Vegetables & Fruits, Dairy & Eggs, Grains & Pulses, Snacks & Beverages, Household, Personal Care, Other, plus any you add yourself from the editor ("+ New category").
- Categories are optional and default to **Uncategorized**, so adding an entry is still two fields and existing data is untouched.
- The day sheet shows the category under the item name.
- Database schema v2 with an additive migration; existing entries become Uncategorized and the preset list is seeded.
- CSV format v2 adds a `category` column. v1 backups still import (their rows become Uncategorized); **v2 backups cannot be read by older app versions**, so export on 1.1.x if you ever need to go back.

## 1.1.3 — 30 October 2026

- The add/edit form is no longer a bottom sheet in its own dialog window. On some devices (reproduced on a Nothing Phone 3a running Nothing OS 4.1) that window was torn down and re-created while the keyboard was open, so the form vanished and re-appeared mid-typing. It is now a full-screen editor rendered inside the activity window, with a close button and Back handling.
- Save and "Save & add another" are pinned at the bottom, so they stay reachable with the keyboard open on any screen size.

## 1.1.2 — 30 October 2026

- Fixed the add-entry sheet sliding behind the on-screen keyboard while typing. The sheet used to size itself to its content, so with the IME open it fought the keyboard inset and alternated between sitting above the keyboard and collapsing to a sliver showing only "Add entry". It now has a fixed frame with an inner scroll area.
- The suggestion panel sizes to its matches again (one match is a short panel, many matches scroll), now that the sheet frame itself is stable.

## 1.1.1 — 29 October 2026

- Fixed the add-entry sheet growing and shrinking on every keystroke, which made it look like the "Add entry" sheet kept reopening and moved the fields and buttons under the finger. The suggestion list now has a fixed height and scrolls internally.
- Fixed a blank "Add entry" form appearing right after saving. The two save actions are separated by a divider, and a tap that lands in the instant after a save can no longer reopen the sheet.
- Added regression tests for both cases.

## 1.1.0 — 29 October 2026

- Added **Check for updates** in Settings.
- Update checks read the public GitHub Releases `releases/latest` endpoint and compare numeric semver tags.
- Update dialog shows version, release notes, and opens the GitHub release page; no in-app download/install.
- Added friendly handling for up-to-date, no releases, offline, rate-limited, server, and malformed-response cases.
- Added version comparison and GitHub release parsing tests.
- Added `AGENTS.md`, a machine-readable project knowledge graph, a query tool, and a completion matrix in the requirements.
- Added release instructions for publishing signed APKs as GitHub releases.
- Version bumped to 1.1.0 / versionCode 2.

## 1.0.0 — 29 October 2026

Initial release.

- Calendar home screen with per-day totals.
- Day detail sheet with item list, count, and total.
- Add/edit/delete entries, undo, and save-and-add-another.
- Day, Monday–Sunday week, and calendar-month totals.
- Item autocomplete with last price/date and a price-reuse chip.
- INR amounts with Indian digit grouping and integer-paise arithmetic.
- Settings for week start and theme.
- CSV export/import with `format_version`, stable UUIDs, duplicate skipping, and validation preview.
- Local-only storage, no internet permission, Android auto-backup disclosure.
- Unit, Room, CSV, and Compose/Robolectric tests.
- Signed release APK generation with a protected keystore outside the repo.
