# Architecture

## Summary

Grocery Ledger is a single-module Android app with a layered structure:

```
Compose UI (typed AppScreen: Calendar / ShoppingList / Settings / Search + BillScanScreen overlay)
   ↓ events / state
MainViewModel (+ UpdateCoordinator, BackupCoordinator, ScanCoordinator)
   ↓ interfaces
ExpenseRepository, ShoppingListRepository, ItemAliasRepository, SettingsRepository, UpdateChecker, BillScanner, LiveTranscriber, VoiceAudioCapture
   ↓
Room (v6) / DataStore / CSV (v3) / GitHub Releases / Opt-in Gemini API (v1/interactions & v1beta BidiGenerateContent WS)
```

The app is deliberately small. There is no multi-module Gradle split or dependency-injection framework; a single `AppContainer` wires the database, repositories (including `itemAliasRepository`), settings, backup manager, update/download/install helpers, Gemini keystore/preprocessor/scanner, and date provider. The package boundaries keep future extraction or replacement possible.

The core is offline-first. The only network paths are the user-initiated GitHub Releases update check/download and the opt-in, user-initiated Gemini API bill/order scan (plus manual **Test key**). Zero new Gradle dependencies are added for scanning.

## Layers

### `domain`

Pure Kotlin and tests:

- `Money` parses and formats INR amounts in integer paise. Display uses Indian grouping (with safe negative formatting including `Long.MIN_VALUE`); cells use compact values rolling over cleanly at `₹1L` and `₹1Cr`; CSV uses fixed two decimals.
- `DateRanges` computes Monday/Sunday weeks, calendar months, 42-cell month grids, and English date labels.
- `SuggestionRanker` ranks suggestions by prefix, word-start, contains, usage, then recency.
- `Units` / `Quantities` / `UnitPrices` handle thousandths-of-unit parsing (with multiplication overflow guard) and derived per-kg, per-L, or per-piece pricing.
- `PriceHistoryCalculator` computes total and unit-price (`UnitPricePoint` / `UnitPriceHistory`) stats in integer paise (percentage in tenths) and chart sampling (`sampleUnitPricesForChart`).
- `BudgetProgress` derives spend fraction, remaining amount, and over-budget amount in integer paise.
- `ShoppingListConverter` converts checked priced shopping items into entries atomically inside a caller-supplied transaction, inheriting each item's latest category (`latestCategoryFor`) or `Uncategorized`.
- `domain/scan` (`BillScanModels`, `BillScanner`, `LiveTranscriber`, `BillScanNormalizer`, `QuickListParser`) defines pure scan contracts and normalization: strict ISO and Indian date parsing (`ResolverStyle.STRICT`), defaulting missing dates to `today` and clamping future dates, dropping blank/non-positive/invalid rows, 80-char name cap, strict fee-line fallback stripping (delivery, handling, surge, tip, etc., recording `ignoredFeesNote`), quantity/unit parsing, case-insensitive category resolution, learned alias rewriting + catalog category inheritance (`aliases` and `catalogCategories` in `BillScanContext`, recording `rawName` and `matchedAliasFrom`), and duplicate detection (`markDuplicates`). `QuickListParser` parses pasted or dictated multi-item grocery notes offline (lines/semicolons/commas preserving thousands commas, bullets/numbering, leading/trailing INR prices, numeric and `half`/`quarter` word quantities + units) into `RawBillItem` lists plus `unparsedLines`, `BillScanner.extractFromText` adds optional AI text extraction, and `LiveTranscriber` / `VoiceAudioCapture` define the pure-Kotlin streaming live-voice transcription contract.
- Repository interfaces (`ExpenseRepository` incl. `entriesForDate`/`addBatch`/`latestPriceFor`, `ShoppingListRepository`, `ItemAliasRepository`, `SettingsRepository` incl. `setScanModel`), models (incl. `GeminiScanModel`), and the injectable `DateProvider`.

No Android, Room, or `org.json` types cross into `domain`.

### `data`

- Room entities/DAOs/database (**schema v6**, exported to `app/schemas/.../6.json`).
- `OfflineExpenseRepository` implements totals, entries (`entriesForDate`), autocomplete, catalog search (`observeCatalogItems`, `latestCategoryFor`, `latestPriceFor`), CRUD, transactional batch insert (`addBatch`, caching distinct categories once and refreshing catalog once per distinct `nameNormalized`), undo restore, import, clearing, and category CRUD. Add/update/restore/import canonicalize categories case-insensitively with `Locale.ROOT` and enforce `require(amountPaise > 0L)`. `restore` and `importAll` use idempotent `insertIgnore` / `insertAllIgnore`.
- `OfflineItemAliasRepository` implements `ItemAliasRepository` over `ItemAliasDao` and the `item_aliases` table (`raw_name_normalized` PK, `canonical_name`, `updated_at`), normalizing keys via `ItemNames.normalize`, skipping identity mappings, observing count, and clearing all aliases.
- `OfflineShoppingListRepository` implements device-only shopping list CRUD, including `updateItem` (trimmed 1–80 chars, drops non-positive amount).
- Categories are stored by name on entries and listed in the `categories` table (schema v2). Renaming updates every entry and catalog row using the category; deleting reassigns them to `Uncategorized`. Schema v3 adds nullable `quantity_milli` and `unit` to entries for unit prices; schema v4 adds the device-only `shopping_items` table; schema v5 adds composite indices `expenses(name_normalized, expense_date, created_at, id)` and `expenses(expense_date, category)` plus `last_category`, `last_quantity_milli`, and `last_unit` on `item_catalog` (additive `MIGRATION_4_5` backfills metadata from each item's latest expense and defaults orphans to `Uncategorized`); schema v6 adds the device-only `item_aliases` table via additive `MIGRATION_5_6`.
- Category totals are a grouped SQL sum over the selected month, exposed as `observeCategoryTotals`; no totals are stored.
- The `item_catalog` table is a derived cache for suggestions, global search, and last-price/category/quantity memory without correlated subqueries. It is maintained transactionally with entry writes and rebuilt in a single pass via `upsertAll` (`rebuildCatalog()`). It can always be rebuilt from `expenses`.
- `CsvBackup` is a pure writer/parser for the versioned CSV format (`format_version = 3`). `CsvBackupManager` writes via `"wt"` truncation (falling back to default mode) and reads bytes in chunks with a hard `MAX_BACKUP_BYTES = 25_000_000` cap before UTF-8 decode.
- `DataStoreSettingsRepository` stores week start, theme, optional `monthly_budget_paise`, and `scan_model` (`GeminiScanModel.HELIUM` / `FLASH_LITE`) with defaults for missing/unknown values.
- `data/scan`:
  - `GeminiKeyStore` stores the user's API key encrypted via `AndroidKeyStore` (`AES/GCM/NoPadding`, 256-bit key, alias `grocery_ledger_gemini_key`, 12-byte random IV, 128-bit GCM tag) in `gemini_key.enc` with atomic `.tmp` write + `fd.sync()`, corrupt-file cleanup, plaintext byte zeroing in `finally`, and masked UI display (`••••ABCD`). Because `backup_rules.xml` and `data_extraction_rules.xml` allowlist only `database` and `file/datastore/`, `gemini_key.enc` (outside `datastore/`) is excluded from both cloud backup and device transfer.
  - `BillMediaPreprocessor` manages `cache/scan_tmp/` (exposed via `FileProvider` `update_file_paths.xml` `<cache-path name="bill_scans" path="scan_tmp/" />`), sniffs/validates `%PDF-` headers with a 10 MB hard cap, decodes/EXIF-rotates (all 8 orientations)/scales images to ≤ 2048 px and compresses to JPEG (4 MB cap), enforces canonical `Path.startsWith` containment on temp deletes, and runs `cleanupTempFiles` on app startup in `GroceryLedgerApplication`.
  - `GeminiBillJson` builds `v1/interactions` payloads with `"store": false`, `document` (PDF) or high-resolution `image` blocks, or text note input (`buildTextExtractRequestBody`), up to 100 known catalog names, and a strict JSON response schema; parses the last `model_output` step's text blocks.
  - `GeminiBillScanner` uses `HttpURLConnection` for `POST /v1/interactions` (`extractBill` and `extractFromText`; 15 s/60 s timeouts, `x-goog-api-key`) and `GET /v1/models/gemini-helium` (10 s/10 s timeouts, manual **Test key** only), mapping HTTP/IO/JSON/empty failures and rethrowing `CancellationException`.
  - `LiveWebSocketClient`, `GeminiLiveTranscribeJson`, `GeminiLiveTranscriber`, and `AndroidVoiceAudioCapture` provide zero-dependency real-time voice dictation in Quick list via `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent` (`models/gemini-transcribe-live-1`, `SMART` mode, up to 100 catalog `customVocabulary` terms, UTF-8-capped `sourceText`, `audio/pcm;rate=16000` 100 ms chunks streamed purely in RAM from `AudioRecord`, `audioStreamEnd` Hybrid VAD flush, and both text/binary JSON WebSocket frame decoding).
- `GitHubUpdateChecker` calls the public GitHub Releases API on IO with 10-second timeouts, validates HTTPS and trusted GitHub hosts (`github.com`, `*.github.com`, `*.githubusercontent.com`, no userInfo, default/443 port) with safe fallbacks, compares numeric semver tags, and parses release metadata (including the APK asset's size and SHA-256 digest). It is only invoked from Settings.
- `ApkDownloader` streams the chosen APK with timeouts, a 100 MB size cap, `expectedSizeBytes` progress fallback when `Content-Length` is missing, digest verification, atomic `.part` promotion with target cleanup on copy failure, and startup `cleanupStaleUpdates` (run on a daemon thread from `GroceryLedgerApplication`). `ApkVerifier` uses null-safe API 28+ signing checks (and API 33+ `PackageInfoFlags.of`) with strict rotation/multi-signer verification; `ApkInstaller` opens Android's installer through a cache-scoped `FileProvider`.
- `GroceryWidgetProvider` queries today's total in a `try/finally` that always calls `pendingResult.finish()`, using light/dark green palette resources, and wires **Add item** (`ACTION_QUICK_ADD`) and **Scan bill** (`ACTION_OPEN_BILL_SCAN`) pending intents.
- No third-party network library is used.

### `ui`

- `MainViewModel` owns selected date/month, category filter, day sheet visibility, editor state (including `focusRequestId` for Save & add another refocus), suggestions, search query/results, shopping suggestions, price history, and snackbar events. It delegates update lifecycle state to `UpdateCoordinator`, export/import state to `BackupCoordinator`, and bill-scan/quick-list/alias/API-key state to `ScanCoordinator`. `applySuggestion` and `useRecentItem` share `withRestoredFields(...)` to restore name, amount, category, and quantity/unit. Shopping list add/check-off auto-fill `latestPriceFor`, and `deleteAllData` also clears learned aliases.
- `GroceryLedgerApp` manages typed `AppScreen` navigation (`Calendar`, `ShoppingList`, `Settings`, `Search`) with a single `BackHandler` (disabled while scanning overlay is open), shared `navigateBackToCalendar()`, and `testTagsAsResourceId = true` on the root `Surface`. It also handles launcher/widget requests (`quickAddRequest`, `openBillScanRequest`, `openShoppingListRequest`). `PriceHistorySheet` overlays above the active screen so closing it from Search keeps the query intact, while editing an entry switches to `Calendar`. `BillScanScreen` overlays when `scanState !is ScanUiState.Idle`.
- `MainActivity` (`launchMode="singleTop"`) accepts `ACTION_SEND` and `ACTION_SEND_MULTIPLE` (`image/*`, `application/pdf`) via `IntentCompat` in `onCreate`/`onNewIntent` for Share Sheet imports from Blinkit, Zepto, Instamart, DMart, or gallery apps, clearing `action`, `EXTRA_STREAM`, and `clipData` after extraction so configuration changes do not replay the share. It also declares static launcher shortcuts (`res/xml/shortcuts.xml`: `scan_bill`, `add_item`, `shopping_list`) and consumes their actions/extras once via `consumeActionOrExtra`.
- `CalendarScreen` shows the month (with horizontal swipe on `MonthGrid`, large-font dot indicator on `DayCell` at `fontScale >= 1.5f`, and top-bar Search button), summary card, clickable **By category** card (with percentage share and filter toggle), grid, stacked **Scan bill** tonal FAB above **Add item**, and day sheet.
- `BillScanScreen` and `BillReviewComponents` implement source picker (incl. **Quick list / Voice**), `QuickListContent` (offline `QuickListParser` + optional **Speak with Gemini Live** dictation with runtime `RECORD_AUDIO` check, live interim transcript card, and optional **Parse with AI**), camera batch capture (`TakePicture`), multi-document picker (`OpenMultipleDocuments`), progress view, failure view (with **Try again** button), and Review screen (store header, editable date capped at `today`, defaulted/clamped date and ignored-fee notes, `"Matched from …"` alias caption, bulk **Select all / Unselect all** and **Set category** `BulkCategoryPickerDialog`, printed-total mismatch warning, possible-duplicate badges, inline item edit/add/remove, partial warning, discard dialog, and atomic save).
- `EntrySheet` handles add/edit/delete, recent-item chips, autocomplete, unit-price preview, refocus via `focusRequestId`, and the date picker.
- `ItemSearchScreen` searches `item_catalog` globally and opens `PriceHistorySheet`.
- `PriceHistorySheet` provides a **Total / Per kg|L|piece** toggle when unit-priced entries exist, plus Compose min/max Y-axis price and oldest/newest X-axis date labels around the chart.
- `ShoppingListScreen` supports editing rows, catalog autocomplete chips, checking off, auto-filled last paid catalog prices with muted `"Tap to add price"` hint on unpriced rows, clear-list confirmation, and converting checked priced items to today's entries with checked count + total on the **Add checked** CTA.
- `SettingsScreen` handles preferences, category rename/delete, **Bill scanning (AI)** (encrypted masked key, **Test key**, **Remove key**, `GeminiScanModel` chips, plus learned item names count and **Clear learned names**), backup, delete-all, and the update check, delegating dialogs to `SettingsDialogs` (incl. `GeminiKeyDialog` with `PasswordVisualTransformation` and non-saved-state `remember`, decimal keyboard on budget input) and `UpdateDialogs`. Text-field `AlertDialog`s set `usePlatformDefaultWidth = false` to avoid Compose + Robolectric dialog idling loops.
- `UiText` lets the ViewModel emit localized resource-backed snackbar messages without holding a `Context`.
- The theme uses Material 3 dynamic colors on Android 12+ and a green fallback palette below that.

## Key calculations

- Entries store only a calendar date (epoch day), not a timestamp, so timezone changes cannot move an entry.
- Day/week/month totals are SQL `SUM` queries over inclusive date ranges. Weeks are Monday–Sunday by default and can cross months or years; months are calendar months.
- No totals are stored. Room `Flow` queries keep the UI live after every mutation.
- Amounts are integer paise everywhere; floating point is never used for stored values.
- Calendar cells show compact, rounded amounts; the summary and day sheet show exact amounts with paise when present.

## Autocomplete

1. Typing two or more characters debounces for 120 ms.
2. The catalog is searched with an escaped `LIKE` query (maximum 500 candidates).
3. `SuggestionRanker` applies prefix → word-start → contains, then usage, recency, and alphabetical order.
4. Results show the last price, date, category, and optional unit price; tapping the Use-price chip fills the full name, amount, category, and last quantity/unit together.

Catalog maintenance:

- Add/update/delete calls refresh the affected normalized names inside the same transaction (including `last_category`, `last_quantity_milli`, and `last_unit`).
- If an item has no entries left, its catalog row is removed.
- Category rename/delete updates catalog `last_category` alongside `expenses`.
- Import clears and rebuilds the catalog in a single pass via `upsertAll` (`rebuildCatalog()`).
- Restoring an undone delete reinserts the entry idempotently (`insertIgnore`) and refreshes the catalog.

## CSV format

Current format (v3):

```
format_version,entry_uid,date,item,amount_inr,category,quantity,unit
3,<uuid>,2026-10-29,Milk,60.00,Dairy & Eggs,1.5,L
```

- v1 (`format_version,entry_uid,date,item,amount_inr`) and v2 (adds `category`) still import. Older app versions reject v3 files.
- `quantity` is thousandths of `unit` rendered as a decimal; `unit` is `kg`, `g`, `L`, `ml` or `piece`. Both may be empty.
- UTF-8 with BOM, CRLF records, RFC 4180 quoting.
- `entry_uid` is generated on insert (UUID v4) and preserved across exports/imports. It makes re-imports idempotent.
- Import validates the header, format version, UUIDs, ISO dates (not future), names (1–80 chars), amounts, and quantity/unit pairs.
- Valid rows are imported in one transaction; invalid rows are reported by line. Newer format versions are rejected before any write.
- Import is merge-only; it never overwrites or deletes existing entries.

## State and lifecycle

- Selected date is kept in `SavedStateHandle`, so it survives process death; in-progress editor drafts survive configuration changes through the ViewModel.
- `refreshToday()` runs on `ON_RESUME` to handle midnight rollover.
- The day sheet and editor are separate modal sheets; opening one closes the other, and the day sheet reopens after a save/delete that started from it.

## Update check and install

- **Source:** GitHub Releases (`/releases/latest`) for the public repository.
- **Trigger:** only the **Check for updates** button in Settings. No polling or background work.
- **Comparison:** numeric semver of the release tag (`v1.9.0`) against `BuildConfig.VERSION_NAME`; build/pre-release suffixes are ignored and `versionCode` is not available from GitHub.
- **Result:** update available with release notes, up to date, no releases, or a friendly failure (offline, rate limit, server, malformed response).
- **In-app install:** `ApkDownloader` streams the APK asset (HTTPS, trusted GitHub hosts only) to `cache/updates/update.apk` through a `.part` file, enforcing a 100 MB cap, falling back to `expectedSizeBytes` for progress, cleaning up target files on copy failure, and verifying GitHub's size and SHA-256 `digest` when present. Stale cached updates are cleaned up on app startup via a daemon thread. `ApkVerifier` checks the package name, a higher `versionCode`, and the signing certificate (null-safe API 28+ checks, API 33+ `PackageInfoFlags.of`, strict rotation/multi-signer validation). `ApkInstaller` exposes the verified file through a cache-scoped `FileProvider` and opens Android's package installer; `REQUEST_INSTALL_PACKAGES` is only used for that handoff.
- **Fallback:** **Open release page** opens GitHub in the browser and keeps the previous manual install path.
- **Publishing:** signed APK + matching `vX.Y.Z` tag + release notes; same package/key; higher `versionCode`; GitHub supplies the SHA-256 digest checked by the app. See `docs/RELEASING.md`.

## Bill and order scanning (opt-in)

- **Entry points:** Android Share Sheet (`ACTION_SEND`/`ACTION_SEND_MULTIPLE` for `image/*` and `application/pdf` from Blinkit, Zepto, Instamart, DMart, or gallery apps) into `MainActivity` (`singleTop`), the **Scan bill** FAB on `CalendarScreen`, the widget **Scan bill** button, or the `scan_bill` launcher shortcut opening `BillScanScreen` for camera batch capture, multi-file picking, or **Quick list / Voice**.
- **Privacy and zero-storage cleanup:** Photo/PDF scans, **Speak with Gemini Live**, and optional **Parse with AI** require a user-supplied Gemini API key encrypted with `AndroidKeyStore` (`AES/GCM/NoPadding`, `gemini_key.enc`). Offline **Quick list / Voice** parsing works without an API key; `RECORD_AUDIO` is requested at runtime only when tapping **Speak with Gemini Live**, and 16 kHz PCM audio streams purely in RAM without touching disk. `backup_rules.xml` and `data_extraction_rules.xml` allowlist only `database` and `file/datastore/`, so `gemini_key.enc` is excluded from cloud backup and device transfer. Bill/text requests set `"store": false`. Temp photos/files live solely in `cache/scan_tmp/`, are deleted immediately inside `finally`/`NonCancellable` blocks after extraction or dismissal, and are swept on startup by `GroceryLedgerApplication`.
- **Pipeline:** `ScanCoordinator` → `BillMediaPreprocessor` (EXIF/2048 px JPEG or `%PDF-` check, 4 MB/10 MB caps) → `GeminiBillScanner` (`POST /v1/interactions`, `gemini-helium` or `gemini-3.5-flash-lite`; `GET /v1/models/gemini-helium` only for manual **Test key**) or offline `QuickListParser` → `BillScanNormalizer` (ISO/Indian dates, future clamping, strict fee-line stripping, category/unit normalization, learned alias rewrite & catalog category inheritance) → `markDuplicates` against `entriesForDate` → `BillScanScreen` Review (with bulk Select/Unselect all & Set category) → transactional `addBatch` + best-effort `itemAliasRepository.saveAliases`.

## Build, shrinking, and CI

- Release builds enable R8 minification and resource shrinking (`app/build.gradle.kts`, ProGuard keep rule for `GroceryWidgetProvider` in `app/proguard-rules.pro`). 1.9.0 `app-release.apk` is **~1.95 MB** (down from ~7.80 MB; zero new Gradle dependencies, 0 R8 missing-class warnings).
- GitHub Actions CI (`.github/workflows/ci.yml`) runs `:app:testDebugUnitTest` and `:app:lintDebug` on push and pull requests to `main`.

## Testing

JVM tests use JUnit 4 + Robolectric:

- Pure tests for money (`₹1L`/`₹1Cr` rollover, negatives), dates, quantities/units (overflow guard), suggestion ranking, price-history & unit-price calculations, budget progress, shopping-list conversion, bill scan normalization (`BillScanNormalizerTest`), release-note formatting, and update version comparison.
- Room in-memory tests for expense and shopping-list repository behavior (including canonical categories, `entriesForDate`, transactional `addBatch` & rollback, idempotent import, single-pass catalog rebuild, and `updateItem`).
- CSV round-trip, v1/v2/v3 compatibility, and validation tests.
- Bill scanner tests for `GeminiBillScanner` (local `HttpServer`, `store: false`, model output parsing, error mapping), `GeminiKeyStore` (AES-GCM mock cipher, atomic write, masking, zeroing, corrupt deletion), and `BillMediaPreprocessor` (`%PDF-` check, size caps, sampling math, containment cleanup).
- GitHub release JSON parsing tests (including HTTPS/trusted-host validation).
- APK download tests (size/checksum/progress fallback/cancellation/copy cleanup) against a local HTTP server.
- Widget provider tests and Compose/Robolectric UI tests for activity launch (and Settings AI scan section/key dialog), calendar & month swipe (and Scan bill FAB), bill scan & review flows (`BillScanUiTest`), item search, category breakdown & filter, budget dialog, settings, add/edit sheet & refocus, price history Total/per-unit mode & axis labels, editable shopping list & autocomplete, and large-font layouts.

In the current tree, there are **235 JVM tests across 35 suites (34 test files)** (including `GeminiLiveTranscriberTest`, `QuickListParserTest`, `ItemAliasRepositoryTest`, plus expanded live-voice, bill-scan, alias, bulk-review, quick-list, widget, shortcut, and shopping-price tests), **11 instrumentation tests** (`GroceryDatabaseMigrationTest` covering `1→2`, `2→3`, `3→4`, `4→5`, `5→6`, `1→5`, and chained `1→6`, plus `ApkVerifierTest`), and **10 black-box AVD tests across 3 suites** in `grocery_ledger_avd_aehd_automation`, with lint reporting **0 errors (29 warnings)**. Physical-device performance and visual checks are still pending.

## Update path

- Room schema JSON is committed; every future schema version needs a migration and migration test.
- CSV is versioned; newer app versions import all older versions.
- Keep the `applicationId` and signing key stable; increase `versionCode`; back up the keystore.
- Publish signed APKs as GitHub releases with matching semver tags so the update checker can find them; keep the asset name ending in `.apk` and leave GitHub's computed SHA-256 digest intact.
- Use the version catalog for dependency/SDK changes and run the full build/lint/test before shipping.
