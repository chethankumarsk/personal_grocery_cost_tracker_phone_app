# Project Knowledge Graph

This is the map for LLM sessions and humans joining the project. It complements the requirements and code; it does not replace either.

- **Machine-readable graph:** [`docs/knowledge-graph.json`](knowledge-graph.json) - 105 nodes, 205 edges
- **LLM handoff:** [`AGENTS.md`](../AGENTS.md)
- **Requirements + completion matrix:** [`REQUIREMENTS.md`](../REQUIREMENTS.md)
- **Architecture:** [`docs/ARCHITECTURE.md`](ARCHITECTURE.md)
- **Release process:** [`docs/RELEASING.md`](RELEASING.md)
- **Price history design:** [`docs/PRICE_HISTORY_DESIGN.md`](PRICE_HISTORY_DESIGN.md) (implemented)

Last updated: 25 December 2026.

Last published release: **1.9.1** (versionCode 18), Room schema **v6**:
- **Quick-list / Voice multi-item entry** (`QuickListParser` offline parser + opt-in **Speak with Gemini Live** dictation powered by `gemini-transcribe-live-1` over `v1beta` `BidiGenerateContent` WebSocket in `SMART` mode that automatically runs **Parse with AI** on stop, preserving text inline on AI error + optional manual Gemini `extractFromText` into `BillScanScreen` Review; offline typing/keyboard mic works without an API key).
- **Learned item aliases, Review bulk helpers & Retry** (additive `MIGRATION_5_6`, `item_aliases` table, `ItemAliasRepository` / `OfflineItemAliasRepository`, alias rewrite + catalog category inheritance in `BillScanNormalizer`, automatic alias learning on save, Settings count & **Clear learned names**, Review **Select all / Unselect all** & bulk **Set category**, and **Try again** on failed scans).
- **Widget Scan bill, static launcher shortcuts & shopping-list prices** (`GroceryWidgetProvider` **Scan bill** button, `res/xml/shortcuts.xml` **Scan bill / Add item / Shopping list** via `MainActivity` → `GroceryLedgerApp`, and `ExpenseRepository.latestPriceFor` auto-fill on add/check-off with muted `"Tap to add price"` hint and checked priced count + total on **Add checked**).
- Verified with **236 JVM tests / 35 suites (34 test files)**, **11 instrumentation tests**, **10 AVD black-box tests (3 suites)**, `lintDebug` **0 errors (29 warnings)**, and signed R8 release APK **~1.95 MB**.

## How to use it in a new session

1. Read `AGENTS.md` first for invariants and commands.
2. Ask the graph for the area you are changing:

```powershell
python tools/knowledge_graph.py autocomplete
python tools/knowledge_graph.py --id data.csv
python tools/knowledge_graph.py --status pending
python tools/knowledge_graph.py --type feature
python tools/knowledge_graph.py --json update
```

3. Open the `path` values on the matching nodes.
4. Check `REQUIREMENTS.md` for acceptance criteria and current status.
5. Make the change, add tests, and update the graph/matrix if the feature or status changes.

The graph is intentionally small: it links the important modules, features, decisions, tests, and external dependencies. It does not duplicate source code.

## Graph at a glance

```mermaid
flowchart TD
    App[Grocery Ledger]

    App --> Activity[MainActivity]
    Activity --> Root[GroceryLedgerApp]
    Activity --> Container[AppContainer]

    Root --> Calendar[CalendarScreen]
    Root --> Search[ItemSearchScreen]
    Root --> Shopping[ShoppingListScreen]
    Root --> Settings[SettingsScreen]
    Root --> Scan[BillScanScreen]
    Calendar --> Day[DaySheet]
    Calendar --> Entry[EntrySheet]
    Calendar --> Scan
    Search --> History[PriceHistorySheet]
    Day --> History
    Settings --> SettingsDlg[SettingsDialogs]
    Settings --> UpdateDlg[UpdateDialogs]
    Root --> VM[MainViewModel]
    App --> Widget[GroceryWidgetProvider]
    Shortcuts["Static shortcuts (shortcuts.xml)"] --> Activity

    VM --> Repo[Repository interfaces]
    VM --> BackupCoord[BackupCoordinator]
    VM --> UpdateCoord[UpdateCoordinator]
    VM --> ScanCoord[ScanCoordinator]
    BackupCoord --> Backup[CsvBackupManager]
    UpdateCoord --> Update[GitHubUpdateChecker]
    UpdateCoord --> Downloader[ApkDownloader]
    UpdateCoord --> Installer[ApkInstaller]
    ScanCoord --> DataScan[data/scan: Scanner/KeyStore/Media]
    ScanCoord --> DomainScan[domain/scan: Normalizer + QuickListParser]
    DataScan --> Gemini[Gemini API v1/interactions]

    Repo --> Room["Room v6: expenses + item_catalog + categories + shopping_items + item_aliases"]
    Repo --> DataStore[DataStore settings]
    Backup --> CSV[Versioned CSV v3]
    Update --> GH[GitHub Releases]
    Downloader --> GH
    Downloader --> Verifier[ApkVerifier]
    Installer --> Android[Android package installer]

    Calendar --> Money[Money / INR]
    Calendar --> Dates[DateRanges]
    Entry --> Ranker[SuggestionRanker]
    Shopping --> Converter[ShoppingListConverter]
    Widget --> Repo
```

## Completed v1

| Area | Status | Where |
| --- | --- | --- |
| Calendar month grid, day totals, month swipe, large-font dot, Today | Done | `ui/calendar/CalendarScreen.kt` |
| Day sheet, item list, exact total, empty state | Done | `ui/calendar/DaySheet.kt` |
| Add/edit/delete, undo, save & add another refocus, validation | Done | `ui/entry/EntrySheet.kt`, `ui/MainViewModel.kt` |
| Day / week / month totals, integer paise, INR formatting (`₹1L`/`₹1Cr`) | Done | `domain/`, `data/local/` |
| Autocomplete, ranking, last price/date, price chip (restores category/quantity) | Done | `domain/suggestion/`, `data/local/` |
| Recent-item quick-add chips (name, price, category, quantity/unit) | Done | `ui/entry/`, `data/local/` |
| Global item search from calendar top bar | Done | `ui/search/ItemSearchScreen.kt`, `data/local/` |
| Per-item price history: Total / per-unit mode, stats, chart axis labels, tap-to-edit | Done | `domain/history/`, `ui/history/`, `data/local/` |
| Category filter for totals, calendar and day sheet | Done | `ui/calendar/`, `data/local/` |
| Optional monthly budget with progress card (decimal keyboard) | Done | `ui/settings/`, `ui/calendar/`, `data/settings/` |
| Optional quantity/unit with derived unit price (overflow-guarded; schema/CSV v3) | Done | `domain/model/Units.kt`, `ui/entry/`, `data/csv/`, `data/local/` |
| Editable shopping list, autocomplete chips, clear confirmation, atomic conversion, auto-filled last paid prices | Done | `ui/shopping/`, `domain/shopping/`, `data/local/` |
| Home-screen widget (today total, Add item, Scan bill) & static launcher shortcuts | Done | `widget/`, `res/xml/shortcuts.xml`, `MainActivity.kt` |
| Categories: presets, custom, canonical `Locale.ROOT`, Settings rename/delete | Done | `ui/entry/`, `ui/settings/`, `data/local/` |
| Clickable monthly category totals with % share toggling filter | Done | `ui/calendar/`, `data/local/` |
| CSV export/import (v3, 25 MB streaming cap, `"wt"` overwrite), dedupe, preview | Done | `data/csv/`, `data/backup/`, `ui/settings/` |
| Settings: week start, theme, delete all, about (+ extracted dialogs) | Done | `ui/settings/SettingsScreen.kt`, `SettingsDialogs.kt`, `UpdateDialogs.kt` |
| UI architecture: coordinators, typed `AppScreen`, `testTagsAsResourceId` | Done | `ui/UpdateCoordinator.kt`, `BackupCoordinator.kt`, `GroceryLedgerApp.kt` |
| Manual GitHub Releases update check (HTTPS + trusted GitHub hosts) | Done | `data/update/`, `ui/settings/` |
| In-app download, progress fallback, startup cleanup, strict signing check | Done | `data/update/ApkDownloader.kt`, `ApkVerifier.kt`, `ApkInstaller.kt` |
| Signed R8-shrunk release build (~1.95 MB 1.9.1) | Done | `app/build.gradle.kts`, `app/proguard-rules.pro` |
| Bill & Blinkit order scanner *(opt-in)* | Done | `domain/scan/`, `data/scan/`, `ui/scan/`, `ScanCoordinator.kt`, `MainActivity.kt` |
| Quick-list / Voice multi-item entry (+ Gemini Live voice) | Done | `domain/scan/QuickListParser.kt`, `domain/scan/LiveTranscriber.kt`, `data/scan/GeminiLiveTranscriber.kt`, `data/scan/GeminiBillScanner.kt`, `ui/scan/BillScanScreen.kt` |
| Learned item aliases, Review bulk helpers & Retry | Done | `data/local/OfflineItemAliasRepository.kt`, `domain/scan/BillScanNormalizer.kt`, `ui/scan/BillReviewComponents.kt`, `ui/settings/` |
| Share Sheet bill import (`ACTION_SEND`/`SEND_MULTIPLE`) | Done | `AndroidManifest.xml`, `MainActivity.kt`, `GroceryLedgerApp.kt` |
| GitHub Actions CI (`testDebugUnitTest` + `lintDebug` on `main`) | Done | `.github/workflows/ci.yml` |
| Unit, Room v6, CSV, scan, live-voice, alias, quick-list, update/download, widget, shortcut, and Compose/Robolectric tests | Done (236 JVM / 35 suites (34 files) + 11 androidTest + 10 AVD) | `app/src/test/`, `app/src/androidTest/` |
| Lint / build | Done — 0 lint errors (29 warnings) | `./gradlew lintDebug` |
| Physical-device visual/performance QA | Pending | Needs a real phone |
| Automatic update checks | Deferred | Decision needed on privacy/UX |
| Spend-intensity shading | Deferred optional requirement | `REQUIREMENTS.md` |

Full per-requirement status is in `REQUIREMENTS.md` section 17.

## Invariants an LLM must preserve

1. Money is integer paise; never floats.
2. Entries store epoch-day dates, not timestamps.
3. Totals are derived SQL sums; never stored.
4. `entry_uid` is stable across export/import; import is merge-only and idempotent.
5. CSV is versioned (`format_version=3`, category plus quantity/unit); older app versions must reject newer files.
6. Room schema changes are additive with migrations; no destructive migrations. Current schema is **v6** (`MIGRATION_5_6`, `6.json` exported), adding the device-only `item_aliases` table.
7. `applicationId` (`dev.groceryledger`) and the release signing key never change.
8. Network use is limited to the user-started GitHub update check/APK download and the opt-in, user-initiated Gemini API bill/order scan & live voice dictation (`POST /v1/interactions` with `store: false`, `wss://.../v1beta.GenerativeService.BidiGenerateContent` with `models/gemini-transcribe-live-1`, `GET /v1/models/gemini-helium` only for manual **Test key**; Keystore-encrypted key excluded from backups). `RECORD_AUDIO` is requested only when starting live dictation and audio is streamed purely in RAM. No analytics, ads, sync, or new Gradle deps. `REQUEST_INSTALL_PACKAGES` exists only to hand a verified APK to Android's installer.
9. UI → ViewModel → repository interfaces → Room/CSV; UI never imports Room entities.
10. All user-facing strings live in resources; keep accessibility and large-font behavior.

## Important flows

### Add an entry

`CalendarScreen` → `MainViewModel.openAdd` → `EntrySheet` → `save` → `OfflineExpenseRepository.add` → Room transaction + `item_catalog` refresh → Flow emits → summary/day sheet update.

### Autocomplete

Name input → 120 ms debounce → `observeSuggestions` → escaped catalog `LIKE` query (≤500) → `SuggestionRanker` → six suggestions with last price/date.

With the name field empty on a new entry, `EntrySheet` instead shows up to five `recentItems` from `ItemCatalogDao.observeRecent` (newest by `last_used_at`, reading `last_category`, `last_quantity_milli`, and `last_unit` directly without correlated subqueries). One tap restores name, last price, last category, and last quantity/unit via `MainViewModel.useRecentItem`. `applySuggestion` shares the same `withRestoredFields(...)` helper.

### Global item search

Calendar top-bar Search opens `ItemSearchScreen` (`AppScreen.Search`), querying `observeCatalogItems` (limit 200, debounced). Tapping a row opens `PriceHistorySheet` layered above Search so closing history preserves the query; editing an entry switches to `AppScreen.Calendar` so `EntrySheet` renders.

### Category management

Settings → Categories → rename or delete. Renames update the category row and every entry and catalog row using it; deletes reassign entries and catalog rows to `Uncategorized` and remove the row. `Uncategorized` is virtual and never edited. Repository methods canonicalize categories case-insensitively with `Locale.ROOT`.

### Category totals

The calendar's **By category** card reads `observeCategoryTotals` for the selected month: a grouped SQL sum over `expenses`, ordered by spend, displaying each category's percentage share of the unfiltered monthly total. It is collapsible, includes `Uncategorized`, and tapping a row toggles the active category filter.

### Price history

The day-sheet history icon, the editor's **Price history** button, or `ItemSearchScreen` sets `MainViewModel.priceHistory`; `OfflineExpenseRepository.observePriceHistory` queries `expenses` by `name_normalized` (newest first, limit 500) and `PriceHistoryCalculator` derives total and unit-price (`UnitPriceHistory`) stats in integer paise (percent in tenths). `PriceHistorySheet` offers a **Total / Per kg|L|piece** toggle when unit-priced entries exist, plus Compose min/max Y-axis price and oldest/newest X-axis date labels around the chart.

### Category filter and budget

`MainViewModel.categoryFilter` is part of the calendar key, so every total, daily aggregate and day-sheet query takes a nullable category and re-emits when it changes. The monthly budget lives in DataStore (`monthly_budget_paise`); `BudgetProgress` derives the fraction, remainder and overspend in integer paise, and the calendar shows it only when no filter is active.

### Unit price

Entries may carry `quantity_milli` (thousandths of the unit, overflow-guarded in `Quantities.parse`) and `unit` (kg, g, L, ml, piece). `UnitPrices.perBaseUnitPaise` normalizes to per-kg, per-litre or per-piece for display and never stores the result; the editor previews it live. Schema v3 adds both columns additively, and CSV v3 writes `quantity`/`unit` while still importing v1/v2.

### Shopping list, widget, and launcher shortcuts

The list lives in its own `shopping_items` table (schema v4) and is never exported. Items can be edited (`ShoppingListRepository.updateItem`), added with catalog autocomplete chips, and cleared after confirmation. Adding an item without an amount or checking off an unpriced item auto-fills `ExpenseRepository.latestPriceFor` (backed by `ItemCatalogDao.findLastPrice`), unpriced rows show a muted `"Tap to add price"` hint, and **Add checked** displays the checked priced item count and total. `ShoppingListConverter` runs inside `database.withTransaction`, turning checked items with an amount into entries for today (inheriting each item's latest category or `Uncategorized`) and deleting them. `GroceryWidgetProvider` reads today's total inside a `try/finally` calling `pendingResult.finish()`, uses light/dark green palette resources, and opens `MainActivity` with **Add item** (`ACTION_QUICK_ADD`) or **Scan bill** (`ACTION_OPEN_BILL_SCAN`). Static launcher shortcuts (`res/xml/shortcuts.xml`: **Scan bill**, **Add item**, **Shopping list**) route through `MainActivity` → `GroceryLedgerApp`.

### CSV restore

File picker → `BackupCoordinator` → `CsvBackupManager.analyze` (bounded 25 MB streaming byte read before UTF-8 decode; exports use `"wt"` truncation) → `CsvBackup.analyze` (validate, dedupe by UID) → preview → `importAll` (`insertAllIgnore`) → single-pass `rebuildCatalog()` (`upsertAll`) → totals/suggestions refresh.

### Bill & Blinkit order scanner, Quick-list / Voice, and learned aliases

Share Sheet (`ACTION_SEND`/`ACTION_SEND_MULTIPLE` for `image/*` and `application/pdf` into `MainActivity` `singleTop`), calendar **Scan bill** FAB, widget **Scan bill** button, or launcher shortcut → `ScanCoordinator` → `BillMediaPreprocessor` (EXIF/2048 px JPEG or `%PDF-` check in `cache/scan_tmp/`, immediate `finally`/`NonCancellable` delete + startup sweep) → `GeminiBillScanner` (`POST /v1/interactions` with `store: false` and Keystore-encrypted `gemini_key.enc` outside the `datastore/` backup allowlist) or offline `QuickListParser` (optional `extractFromText`; keyboard mic requires no extra permissions) → `BillScanNormalizer` (ISO/Indian dates, future clamp, fee stripping, learned alias rewrite & catalog category inheritance) → `markDuplicates` → `BillScanScreen` Review (bulk Select/Unselect all & Set category, **Try again** on failure) → transactional `addBatch` + best-effort `itemAliasRepository.saveAliases`. Learned names are counted and clearable in Settings (**Clear learned names**) and cleared by **Delete all data**.

### Update check and install

Settings “Check for updates” → `UpdateCoordinator` → `GitHubUpdateChecker` (HTTPS + trusted GitHub hosts only) → GitHub `/releases/latest` → semver comparison → dialog with notes (`UpdateDialogs`). **Download and install** → `ApkDownloader` (cache, 100 MB cap, `expectedSizeBytes` progress fallback, GitHub SHA-256 digest, copy cleanup, startup `cleanupStaleUpdates` daemon thread) → `ApkVerifier` (null-safe API 28+/33+ package, higher versionCode, strict rotation/multi-signer check) → `ApkInstaller` (FileProvider) → Android's package installer. **Open release page** remains the browser fallback.

## External dependencies and source

- Repository: <https://github.com/chethankumarsk/personal_grocery_cost_tracker_phone_app>
- Releases: <https://github.com/chethankumarsk/personal_grocery_cost_tracker_phone_app/releases>
- Update API: `https://api.github.com/repos/chethankumarsk/personal_grocery_cost_tracker_phone_app/releases/latest`
- Latest published release: **`v1.9.1`** (versionCode 18), with signed APK asset and `.sha256` file on GitHub Releases (authoritative checksum).
- GitHub Releases is preferred over raw Git tags because it provides release notes, a stable latest release, a signed APK asset, and a SHA-256 digest for verification.

## Maintaining the graph

When adding or changing a feature:

1. Add/update nodes in `docs/knowledge-graph.json` for the feature, module, requirement group, or decision.
2. Add edges to the files/modules/tests it uses or implements.
3. Set `status` to `done`, `partial`, `pending`, or `deferred`.
4. Update this document’s summary table and `REQUIREMENTS.md` section 17.
5. Validate:

```powershell
python -c "import json; json.load(open('docs/knowledge-graph.json', encoding='utf-8'))"
python tools/knowledge_graph.py
```

The graph schema is intentionally simple: every node has `id`, `type`, `label`, `status`, and optional `path`/`summary`; every edge has `from`, `to`, and `type`.
