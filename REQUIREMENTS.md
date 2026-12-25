# Grocery Cost Tracker — Requirements

- **Version:** 1.5 (released 1.9.1 on schema v6)
- **Date:** 25 December 2026
- **Status:** v1 + categories + category filter + clickable monthly category totals (% share) + recent-item chips + per-item price history (Total / per-unit mode + axis labels) + global item search + monthly budget + unit price + editable shopping list with autocomplete & auto-filled prices + home-screen widget (Add item + Scan bill) & static launcher shortcuts + manual check/in-app update + R8 release shrinking + CI + opt-in bill scanner + quick-list/voice entry (with Gemini Live voice dictation & auto AI parse) + learned item aliases & review bulk helpers implemented (1.9.1 published); physical-device QA pending
- **App name:** Grocery Ledger
- **Platform:** Android, single user, offline-first, INR

## 0. Implementation status (25 December 2026)

- v1, categories, category management, clickable monthly category totals with percentage share, global item search, unit-price history mode, editable shopping list with autocomplete and auto-filled prices, R8 shrinking, CI, both update paths, the opt-in **Bill & Blinkit Order Scanner**, quick-list/voice entry, learned item aliases, widget Scan bill button, and static launcher shortcuts are implemented in Kotlin + Jetpack Compose with Room (**schema v6**) and DataStore (see section 5.16 and `CHANGELOG.md`).
- **Added in 1.9.0 / 1.9.1:**
  - **Speak with Gemini Live (`gemini-transcribe-live-1`)** (SCAN-9): opt-in, in-app live voice dictation inside **Quick list / Voice** over `v1beta` `BidiGenerateContent` WebSocket (`LiveTranscriber`, `GeminiLiveTranscriber`, `GeminiLiveTranscribeJson`, zero-dependency RFC 6455 `LiveWebSocketClient`, `AndroidVoiceAudioCapture`) in `SMART` mode with catalog `customVocabulary` (up to 100 items), `sourceText` seeding, live **Hearing…** interim card, 9-minute graceful auto-stop, in-RAM 16 kHz PCM capture (`RECORD_AUDIO` requested only on tap; offline Quick-list typing and keyboard mic remain available without an API key), automatic **Parse with AI** on transcription finish (1.9.1), and inline Quick-list error recovery preserving dictated text on AI parse failure.
- **Added in 1.8.0:**
  - **Quick-list / Voice multi-item entry** (SCAN-9): offline `QuickListParser` plus optional Gemini `extractFromText` into the existing `BillScanScreen` Review UI; works without an API key, and keyboard mic dictation requires no extra permissions.
  - **Learned item aliases, Review bulk helpers & Retry** (SCAN-10..SCAN-12): additive Room `MIGRATION_5_6` (`item_aliases` table, `ItemAliasRepository` / `OfflineItemAliasRepository`), automatic alias rewrite + catalog category inheritance in `BillScanNormalizer`, automatic alias learning on saving reviewed bills, Settings learned-name count & **Clear learned names** (also cleared by **Delete all data**), **Select all / Unselect all** and bulk **Set category** (`BulkCategoryPickerDialog`), and a **Try again** button on failed scans.
  - **Widget Scan bill, launcher shortcuts & shopping-list prices** (SHOP-5, WIDGET-4): **Scan bill** button on the home-screen widget, static launcher shortcuts (**Scan bill**, **Add item**, **Shopping list** in `res/xml/shortcuts.xml` wired through `MainActivity` → `GroceryLedgerApp`), and shopping list auto-filled last paid catalog prices (`ExpenseRepository.latestPriceFor` on add and check-off, muted `"Tap to add price"` hint, checked priced count + total on **Add checked**).
- Automated tests: **236 JVM tests across 35 suites (34 test files)** (0 failures, deterministic across reruns) and **11 instrumentation tests** (`GroceryDatabaseMigrationTest` 7/7 incl. `5→6` and `1→6`, `ApkVerifierTest` 4/4).
- Black-box AVD automation (`grocery_ledger_avd_aehd_automation`): **10 UiAutomator tests across 3 suites** (`AppSmokeTest`, `AddEntrySheetTest`, `FeatureFlowsTest`).
- Debug and signed release APKs build; R8 minification and resource shrinking keep 1.9.1 `app-release.apk` at **~1.95 MB** (zero new Gradle dependencies). `lintDebug` reports **0 errors (29 warnings)** with `UnusedResources` clean.
- CI workflow `.github/workflows/ci.yml` runs `:app:testDebugUnitTest` and `:app:lintDebug` on push and pull requests to `main`.
- Release package: `dev.groceryledger`; version **1.9.1 / versionCode 18**; minSdk 26, compile/target SDK 36.
- Release keystore created outside the repository; the first real install should use the signed release APK.
- Network is used only for the user-initiated GitHub Releases check/download and the opt-in, user-initiated Gemini API bill/order scan & live voice dictation (plus manual **Test key**).
- LLM/developer context: `AGENTS.md`, `docs/KNOWLEDGE_GRAPH.md`, and the machine-readable `docs/knowledge-graph.json`.
- GitHub release **v1.9.1** is the latest published release; the update checker resolves it. The 1.4.0 → 1.5.2 upgrade still needs a physical-device pass.
- Remaining: manual visual/performance QA on a physical Android phone and an end-to-end in-app update test against a published newer release.

---

## 1. Summary

A calendar-first Android app for recording grocery purchases item by item and seeing exactly how much was spent on any day, week, or month. Each calendar day can hold any number of entries (item name + cost). Day cells show that day's spend, a summary always shows the selected date's day/week/month totals, and typing an item name suggests previously used items along with the last price paid.

The app is deliberately small: no accounts, no cloud, no ads, no analytics. Spending data is stored locally. The only network features are the manual GitHub Releases update check and the optional in-app update download the user starts; Android's optional system backup may include app data if enabled. Nothing is deleted automatically, and a one-tap CSV export/import provides a backup the user controls, so data can be restored after an accidental clear.

## 2. Goals and success criteria

| Goal | Success criterion |
| --- | --- |
| G1 — Fast entry | A repeat item can be logged in under 10 seconds: tap day → type 2–3 letters → tap suggestion → enter amount → save. |
| G2 — Correct totals | Day, week, and month totals are exact to the paisa and update immediately after any add/edit/delete. |
| G3 — Good recall | Previous items appear as suggestions while typing; the last price and date are visible before confirming. |
| G4 — Private and offline-first | All core features work offline. The app requests no network data except a manual GitHub update check and an optional update download the user starts; it stores everything locally and has no account or app server. |
| G5 — Low friction | No mandatory setup, onboarding, account, or category assignment. |
| G6 — Data safety | Export → clear → import restores all entries, totals, and suggestions with no duplicates; nothing is deleted automatically. |
| G7 — Easy to evolve | Adding a field or feature, bumping Android versions, and shipping an update are localized changes; every update preserves existing data. |

## 3. Scope

### In scope (v1)

- Month calendar with per-day totals.
- Day view listing all items bought that day.
- Add, edit, and delete item entries (name, amount, date).
- Day, week, and month spending totals for the selected date.
- Autocomplete from previously entered item names, with last price/date.
- Minimal settings (week start, theme) and local data safety: Android auto-backup plus CSV export and import.
- Manual update check against the project's GitHub Releases page, with optional in-app download and install plus the release page as a browser fallback.

### Out of scope (v1)

- Accounts, cloud sync, sharing, or multi-device use.
- Income tracking, refunds, or negative amounts.
- Budgets, alerts, or spending limits.
- Receipt photos, OCR, barcode scanning.
- Shopping lists or recurring entries.
- Charts, cross-store price comparison, and category filtering.
- Multi-currency; currency is fixed to INR.
- iOS or web versions.
- Ads, telemetry, or crash reporting that sends data off-device.
- Automatic update polling and in-app APK download/install in v1 (manual check only).

## 4. Target user and key journeys

**Primary user:** One person in India who buys groceries several times a week and wants a lightweight record of what was spent, without a full personal-finance app.

**Journey 1 — Log a shopping trip:** Open app → today is already selected → tap **Add** → type "mi" → pick "Milk" → last price ₹60 is shown → enter ₹62 → Save → add the next item with **Save & add another**.

**Journey 2 — Check spending:** Open app → see today's day/week/month totals → tap a date in the calendar → see the items and that day's total.

**Journey 3 — Fix a mistake:** Tap a day → tap an entry → change the amount or date → save; totals update. Or delete and use **Undo** from the snackbar.

## 5. Functional requirements

Priorities use MoSCoW: **Must**, **Should**, **Could**.

### 5.1 Calendar (home)

- **CAL-1 (Must):** Show a month grid for the current month on launch. Today is visually outlined; the selected day is filled/highlighted.
- **CAL-2 (Must):** Each day cell shows the day number and, when the day has entries, the day's total in compact form. Days with no entries show no amount.
- **CAL-3 (Must):** Previous/next month navigation via arrow buttons and horizontal swipe on `MonthGrid`. The next-month arrow and forward swipe are disabled when the current month is displayed, because entries cannot be future-dated.
- **CAL-4 (Must):** A **Today** action returns to the current month and selects today.
- **CAL-5 (Must):** Weekday headers and grid columns follow the week-start setting. Days from adjacent months are shown muted; tapping one navigates to that month and selects the date (not allowed for future dates).
- **CAL-6 (Must):** A summary card for the selected date shows three totals with explicit period labels:
  - **Day** — e.g. "Day · 29 Oct"
  - **Week** — e.g. "Week · 26 Oct – 1 Nov"
  - **Month** — e.g. "Month · Oct 2026"
- **CAL-7 (Must):** Tapping a day opens that day's detail sheet. The summary card updates to the selected day.
- **CAL-8 (Must):** The month title is shown as "October 2026". No future dates can be selected or added.
- **CAL-9 (Should):** Spend-intensity shading on day cells (higher spend = slightly stronger tint), using the theme color at low opacity. Never the only indicator of a value.

### 5.2 Day detail

- **DAY-1 (Must):** A bottom sheet for the selected date showing the weekday/date, item count, and day total.
- **DAY-2 (Must):** Entries are listed as rows with item name and amount, in the order they were added (oldest first).
- **DAY-3 (Must):** Tapping a row opens the edit sheet for that entry.
- **DAY-4 (Must):** Empty state: "No items on this day" with an **Add item** button.
- **DAY-5 (Must):** An **Add item** action is always available in the day sheet.
- **DAY-6 (Should):** The sheet is scrollable and handles long lists without layout breakage.

### 5.3 Add / edit / delete entry

- **ENT-1 (Must):** Fields: **Item name** (required), **Amount in ₹** (required), **Date** (required, defaults to the selected calendar day).
- **ENT-2 (Must):** Name is trimmed, must be 1–80 characters, and may contain any Unicode (English, Devanagari, etc.).
- **ENT-3 (Must):** Amount accepts digits and at most two decimal places, must be greater than ₹0 and at most ₹10,00,000 per entry. Numeric keypad with a ₹ prefix. Invalid input shows an inline error and is never written; Save is disabled while a write is in progress.
- **ENT-4 (Must):** Date defaults to the selected day and cannot be later than today. Changing the date moves the entry to that day and updates all affected totals.
- **ENT-5 (Must):** Save writes the entry and closes the sheet; the calendar and totals update immediately. Double-tapping Save must not create duplicates.
- **ENT-6 (Should):** **Save & add another** keeps the date, clears name and amount, and focuses the name field for the next item.
- **ENT-7 (Must):** Editing any field (including name and date) updates the entry, totals, and suggestion data consistently.
- **ENT-8 (Must):** Delete is available from the edit sheet and removes the entry immediately, followed by a 5-second snackbar with **Undo**. No blocking confirmation dialog.
- **ENT-9 (Must):** The same item name may be added more than once on the same day (e.g. two milk purchases); entries are not merged.
- **ENT-10 (Must):** Dismissing the add/edit sheet with unsaved changes asks "Discard entry?" before closing.
- **ENT-11 (Must):** Keyboard flow: name → Next → amount → Save. The amount field opens the numeric keypad.

### 5.4 Autocomplete and price memory

- **SUG-1 (Must):** Suggestions appear after at least 2 characters are typed in the item name field. Maximum 6 suggestions, displayed in a dropdown below the field.
- **SUG-2 (Must):** Matching is case- and whitespace-insensitive, using this rank order:
  1. Name starts with the query.
  2. Any word in the name starts with the query.
  3. Name contains the query anywhere.
  4. Within the same rank: most-used items first, then most recently purchased.
- **SUG-3 (Must):** Each suggestion shows the most recent price paid and the date it was paid, e.g. "Milk — ₹60 on 12 Oct". When that purchase recorded a quantity and unit, its normalized price is appended too, e.g. "Rice — ₹80 on 12 Oct · ₹40/kg". Items without a quantity show no unit price.
- **SUG-4 (Should):** The last price appears as a separate "Use ₹60" chip/button inside the suggestion. Tapping the chip fills **both** the full item name and the amount field with that price (plus its last category and quantity/unit when recorded, clearing any stale quantity otherwise), replacing whatever was typed; tapping the row name fills only the name and leaves the amount untouched.
- **SUG-5 (Must):** Free text is always allowed; selecting a suggestion is optional and never required.
- **SUG-6 (Must):** Names that differ only by case or extra spaces are treated as the same item for suggestions. The most recent spelling is displayed.
- **SUG-7 (Must):** Suggestions work fully offline and respond within 150 ms with 20,000 entries and 5,000 distinct items.
- **SUG-8 (Must):** With no matching history, no suggestions are shown; the user can still save the new name.
- **SUG-9 (Must):** Deleting or renaming entries keeps suggestion data consistent. An item with no remaining entries disappears from suggestions.
- **SUG-10 (Could):** When the name field is empty, show up to 5 recent item chips for quick re-entry.

**Last-price definition:** the amount of the item's most recent entry by expense date, with creation time breaking ties. It is display-only unless the user taps the price chip.

### 5.5 Totals and calculations

- **TOT-1 (Must):** **Day total** = sum of all entries whose date equals the selected date.
- **TOT-2 (Must):** **Week total** = sum of entries from the start of the week containing the selected date through the following 6 days, using the configured week start (default Monday). A week may span two months or two years.
- **TOT-3 (Must):** **Month total** = sum of entries whose date falls in the calendar month of the selected date. Entries from adjacent months shown in the grid are never included.
- **TOT-4 (Must):** All arithmetic uses integer paise, never floating point. No rounding of stored values.
- **TOT-5 (Must):** Totals and the calendar refresh immediately after any add, edit, delete, or import, without a manual refresh.
- **TOT-6 (Must):** Amounts display in INR with Indian digit grouping (e.g. ₹1,23,456.78). Paise are shown only when non-zero (₹60, not ₹60.00), except in CSV export, which always uses two decimals.
- **TOT-7 (Must):** Calendar cells show amounts rounded to the nearest rupee for glanceability; the day sheet and summary card show exact amounts. Full exact values are available to accessibility services.
- **TOT-8 (Must):** An empty day/week/month shows ₹0, never a blank or an error.
- **TOT-9 (Must):** Dates are based on the device's local calendar date. Entries store a date only, never a time-of-day, so timezone changes cannot move an entry to another day.
- **TOT-10 (Should):** After midnight, "today" refreshes when the app resumes.

**Worked example (Monday week start, today = Thu 29 Oct 2026):**
Entries: 25 Oct ₹100, 26 Oct ₹200, 29 Oct ₹50, 1 Nov ₹75.

- Day (29 Oct) = ₹50.
- Week (26 Oct – 1 Nov) = ₹325.
- Month (Oct 2026) = ₹250 (₹200 + ₹50; 1 Nov is excluded).

With Sunday week start, the week containing 29 Oct is 25–31 Oct and totals ₹350.

### 5.6 Settings

- **SET-1 (Must):** Week starts on **Monday** (default) or **Sunday**. Changing it updates the grid and week totals immediately.
- **SET-2 (Should):** Theme: System / Light / Dark. Material 3 dynamic color is used on Android 12+.
- **SET-3 (Must):** Export all entries to CSV via the Android share/save sheet.
- **SET-4 (Must):** Import a CSV created by the app. Import merges into existing data, skips duplicates by `entry_uid`, previews the counts before writing, and never deletes existing entries. See DAT-6 to DAT-9.
- **SET-5 (Must):** "Delete all data" with a strong confirmation dialog. The dialog offers **Export backup first**. Deletes all entries and suggestion history (and clears any active category filter and price history state) while keeping preferences, categories, and the shopping list.
- **SET-6 (Must):** About section: app version and a plain-language privacy note: core features work offline; network is used only for the manual update check and an update download the user starts; spending data is stored locally; Android system backup may include the app's data if the user has backup enabled. No external links required.
- **SET-7 (Must):** No currency selector; INR is fixed.
- **SET-8 (Must):** A **Check for updates** action that queries GitHub Releases only when tapped. See section 5.8.

### 5.7 Data management

- **DAT-1 (Must):** Entries persist locally across app restarts and updates. Data is never auto-deleted or expired.
- **DAT-2 (Must):** Android Auto Backup is enabled so data can be restored when migrating devices. It is a system-level feature and may upload app data to the user's Google account if system backup is enabled; this is disclosed in About. It is best-effort and does not replace the CSV backup.
- **DAT-3 (Must):** An entry write and its suggestion-catalog update happen in one database transaction; a crash cannot leave them inconsistent.
- **DAT-4 (Must):** CSV export format: RFC 4180 compliant, UTF-8 with BOM for Excel compatibility, columns `format_version,entry_uid,date,item,amount_inr,category,quantity,unit`, dates as `yyyy-MM-dd`, amounts always with two decimals, sorted by date then creation order. `format_version` is `3` for this release. Filename `grocery-spending-YYYY-MM-DD.csv`. Future fields are added as new columns with a version bump; existing columns never change meaning.
- **DAT-5 (Must):** The display name of an item in suggestions follows the most recent entry's spelling (latest expense date, then creation time).
- **DAT-6 (Must):** CSV import reads a file through the system file picker. The header is required and columns may be in any order; `format_version` must be an integer the app supports (currently `1`, `2`, `3`) and each row's `entry_uid` must be a valid UUID. A file with a newer `format_version` is rejected with an "update the app first" message instead of importing a partial file. Unknown extra columns are ignored. Unreadable files or files missing required columns are rejected before anything is written; individual bad rows are handled per DAT-8.
- **DAT-7 (Must):** Import merges by `entry_uid`: rows whose UID already exists (in the app or earlier in the file) are skipped as duplicates. Existing entries are never overwritten or deleted by an import. CSV import is for backup/restore, not bulk editing: changing a row without changing its UID means the change is not applied.
- **DAT-8 (Must):** Before writing, show a preview: number of new entries, duplicates skipped, and invalid rows. A row is invalid if its UID is not a UUID, its date is malformed or in the future, its name is blank or over 80 characters, or its amount is not a valid value within the entry limits. Valid rows are imported in one transaction; invalid rows are reported with line numbers and reasons, and the rest still import. Totals and suggestions refresh afterwards.
- **DAT-9 (Must):** Importing an export into an empty app fully restores the entries and suggestion history, with the same day/week/month totals.
- **DAT-10 (Must):** Data remains until the user deletes individual entries, uses **Delete all data**, or clears/uninstalls the app (which removes the local copy; system backup may restore it). No automatic cleanup or expiry.

### 5.8 Update check and in-app update

- **UPD-1 (Must):** Settings includes **Check for updates**, which contacts the public project's GitHub Releases API (`/releases/latest`) only when the user taps it. No background or automatic polling.
- **UPD-2 (Must):** Compare the latest published release tag (expected `vX.Y.Z`) numerically with the installed `versionName`. Show one of: update available, up to date, no releases published, or a friendly failure.
- **UPD-3 (Must):** On update available, show the latest version, installed version, release notes (plain text), and two actions: **Download and install** when the release has an APK asset, and **Open release page** which opens the GitHub release in the browser (retained as the manual fallback). The app never installs silently; Android's package installer shows its own confirmation.
- **UPD-4 (Must):** Network failures, timeouts, GitHub rate limits, invalid responses, and `404` (no releases) are handled without crashing. Metadata requests use a 10-second connect/read timeout; APK downloads use 15-second connect and 60-second read timeouts. Requests send no spending data.
- **UPD-5 (Must):** Release publishing requires a normal (not draft/pre-release) GitHub release, a tag matching `versionName` with a `v` prefix, a signed APK asset, the same `applicationId`, the same signing key, and a higher `versionCode`. See `docs/RELEASING.md`.
- **UPD-6 (Should, deferred):** An optional daily automatic check with a non-blocking notification. Requires an explicit privacy/UX decision; checks remain manual-only.
- **UPD-7 (Must):** `INTERNET` covers the update check/download. `REQUEST_INSTALL_PACKAGES` is added solely so the in-app path can hand a verified APK to Android's installer. No analytics, accounts, or app server are introduced.
- **UPD-8 (Must):** Before an in-app install, the downloaded file must match GitHub's published size and SHA-256 digest (when the asset provides one), declare the same package name, have a higher `versionCode`, and be signed with a key matching the installed app. A failed check deletes the file and shows a friendly error; a signature mismatch is never installed.
- **UPD-9 (Must):** APK downloads start only on an explicit tap, write to a temporary file in the app cache, never exceed 100 MB, are removed on failure or cancellation, and are exposed to the installer only through a cache-scoped `FileProvider`. No background downloading.

### 5.9 Categories

- **CAT-1 (Must):** Every entry carries exactly one category. The default is **Uncategorized**; choosing a category is optional so quick entry stays two fields.
- **CAT-2 (Must):** A preset list is seeded on first run: Vegetables & Fruits, Dairy & Eggs, Grains & Pulses, Snacks & Beverages, Household, Personal Care, Other.
- **CAT-3 (Must):** New categories can be added from the entry editor; names are trimmed, whitespace-collapsed, case-insensitively unique, at most 40 characters, and cannot be "Uncategorized".
- **CAT-4 (Must):** The day sheet shows the category under the item name, hidden for Uncategorized.
- **CAT-5 (Must):** CSV `format_version` 2 adds a `category` column. v1 files still import and their rows become Uncategorized. Older app versions reject v2+ files.
- **CAT-6 (Must):** Schema v2 is additive: an `ALTER TABLE` with a default plus a new `categories` table, seeded by the migration. No entries are lost.
- **CAT-7 (Must):** Settings lists every category except the virtual `Uncategorized` one. A category can be renamed; the new name follows the same validation as adding and all entries using it are updated. A category can be deleted after confirmation; its entries move to `Uncategorized`. `Uncategorized` cannot be renamed or deleted.
- **CAT-8 (Must):** A collapsible **By category** card under the Day/Week/Month summary lists every category with its total, item count, and percentage share of the unfiltered monthly total. `Uncategorized` is included and labelled consistently; categories are ordered by spend, highest first. Tapping a row toggles the active category filter.
- **CAT-9 (Should):** Filtering the day/week/month summary and day sheet to a single category. The summary, calendar day totals and day sheet all follow the selected filter; `Uncategorized` can be filtered like any other category.

### 5.10 Price history

- **PRICE-1 (Must):** A purchase history is available for any item name, opened from the day sheet or from the edit form. It lists every recorded purchase with date and amount, newest first.
- **PRICE-2 (Must):** The header shows the latest price paid and, once there are two purchases, the change versus the previous purchase as an amount, a percentage in tenths, and the previous price/date.
- **PRICE-3 (Must):** Aggregate stats show average, low, high, and purchase count. All arithmetic is integer paise; the percentage is the only derived ratio and never affects stored money.
- **PRICE-4 (Must):** A trend chart with Compose min/max Y-axis price and oldest/newest X-axis date labels is shown for two or more purchases; the `Canvas` is decorative for accessibility while stats and text carry the meaning. When unit-priced purchases exist, a **Total / Per kg|L|piece** toggle switches header, stats, chart, and purchase rows to normalized unit prices (`UnitPriceHistory`).
- **PRICE-5 (Must):** A single purchase shows that purchase plus an explanation that there is nothing to compare yet. No chart is drawn.
- **PRICE-6 (Must):** Tapping a purchase opens that entry in the editor. Editing or deleting entries refreshes the history immediately.
- **PRICE-7 (Must):** History is matched by normalized item name (case and whitespace insensitive), uses the existing `expenses(name_normalized)` index, and caps at the latest 500 purchases with a visible note when truncated.

### 5.11 Monthly budget

- **BUD-1 (Must):** An optional monthly budget can be set or cleared in Settings. It is a device setting stored in DataStore, not an entry and not part of CSV backups.
- **BUD-2 (Must):** When a budget is set and no category filter is active, the calendar shows the month's spend against the budget with a progress bar, remaining amount, and an over-budget amount in the error colour.
- **BUD-3 (Must):** Budget maths is pure Kotlin over integer paise; the progress fraction is the only derived value and is clamped to 0..1 for display.
- **BUD-4 (Must):** Budgets are not exported or imported; the CSV format is unchanged by this feature. Clearing the budget hides the card immediately.

### 5.12 Unit price

- **UNIT-1 (Must):** An entry optionally records a quantity and a unit from kg, g, L, ml, or piece. The amount remains the total price paid.
- **UNIT-2 (Must):** Quantities are stored as integer thousandths of the chosen unit; up to three decimals are accepted and the quantity must be greater than zero.
- **UNIT-3 (Must):** A normalized unit price is derived for display: per kg for weight, per L for volume, per piece for count. It is rounded half up to the nearest paise and never stored.
- **UNIT-4 (Must):** The editor shows a live unit-price preview when amount, quantity, and unit are valid, and both the day sheet and price history show the derived unit price.
- **UNIT-5 (Must):** Schema v3 adds nullable `quantity_milli` and `unit` columns with an additive migration and a migration test. Existing entries keep no quantity.
- **UNIT-6 (Must):** CSV `format_version` 3 adds `quantity` and `unit`. v1/v2 files still import with no quantity; invalid quantity or unit values are reported per row and the rest still import.

### 5.13 Shopping list

- **SHOP-1 (Must):** A shopping list screen holds scratch items with an optional amount. It is stored on the device only and is never written to CSV.
- **SHOP-2 (Must):** Items can be added (with catalog autocomplete chips after 2 characters), edited (name and optional amount via dialog), checked, unchecked, deleted, and cleared (with confirmation). Checked items sort after unchecked ones.
- **SHOP-3 (Must):** **Add checked to today** creates one entry per checked item that has an amount, on today's date (inheriting the item's latest recorded category or `Uncategorized`), then removes those items atomically in a transaction. Items without an amount stay on the list.
- **SHOP-4 (Must):** The screen is reachable from the calendar's top bar and behaves with Back the same as the other full-screen screens.
- **SHOP-5 (Should):** Adding an item with a blank amount or checking off an unpriced item auto-fills the item's last paid catalog price via `ExpenseRepository.latestPriceFor`. Unpriced rows show a muted `"Tap to add price"` hint, and the **Add checked** button shows the checked priced item count and formatted total when at least one checked item has a positive amount.

### 5.14 Home-screen widget and launcher shortcuts

- **WIDGET-1 (Must):** A home-screen widget shows today's total and an **Add item** action using light/dark green palette resources.
- **WIDGET-2 (Must):** Tapping the widget opens the app directly in the add-entry form; it never writes an entry by itself.
- **WIDGET-3 (Must):** The widget refreshes when the app is left and periodically, always finishes `pendingResult` in `try/finally`, and shows `Today ₹0` before the first refresh.
- **WIDGET-4 (Should):** The widget includes a **Scan bill** shortcut button (`ACTION_OPEN_BILL_SCAN`), and `res/xml/shortcuts.xml` defines three static app-icon launcher shortcuts (**Scan bill**, **Add item**, **Shopping list**) routed through `MainActivity` to `GroceryLedgerApp` (clearing actions/extras once consumed so rotation does not replay them).

### 5.15 Global item search

- **SRCH-1 (Must):** Reachable from the calendar top bar, **Search items** queries the `item_catalog` table across all recorded items (up to 200 results, debounced).
- **SRCH-2 (Must):** Each row shows the item name, non-Uncategorized category, last price (with unit price when recorded) and date, and purchase count.
- **SRCH-3 (Must):** Tapping a result opens `PriceHistorySheet` directly; closing it returns to search with the query intact, while editing an entry switches to Calendar so the editor renders.

### 5.16 Bill & Blinkit order scanner *(opt-in)*

- **SCAN-1 (Must):** Accepts PDFs and images via Android Share Sheet (`ACTION_SEND`/`ACTION_SEND_MULTIPLE`, `singleTop`, `image/*` and `application/pdf`, e.g., Blinkit, Zepto, Instamart, DMart) and via the calendar **Scan bill** FAB (batch camera capture or `OpenMultipleDocuments`). Clears shared intent extras/`clipData` after handling.
- **SCAN-2 (Must):** Calls `POST https://generativelanguage.googleapis.com/v1/interactions` with `store: false` only when the user starts a scan, using the selected model (`gemini-helium` default or `gemini-3.5-flash-lite`) and the user's own API key. `GET /v1/models/gemini-helium` is invoked only by manual **Test key**. Zero analytics, ads, background sync, or new Gradle dependencies.
- **SCAN-3 (Must):** Encrypts the user's API key via `AndroidKeyStore` (`AES/GCM/NoPadding`, 256-bit key) in `gemini_key.enc` outside the `datastore/` backup allowlist (`backup_rules.xml` and `data_extraction_rules.xml`), zeroing plaintext buffers and never persisting raw keys in saved instance state.
- **SCAN-4 (Must):** Preprocesses media in `cache/scan_tmp/` (`%PDF-` check + 10 MB cap; images EXIF-rotated/scaled to ≤ 2048 px JPEG + 4 MB cap), deletes temp files immediately in `finally`/`NonCancellable` blocks after extraction or dismissal, and sweeps stale temp files on app startup.
- **SCAN-5 (Must):** `BillScanNormalizer` parses ISO and Indian date formats (`ResolverStyle.STRICT`), defaults missing dates to today and clamps future dates, drops blank/non-positive/invalid rows, enforces the 80-char name cap, resolves categories/units, and strips delivery, handling, surge, tip, and similar fee lines (surfacing `ignoredFeesNote`).
- **SCAN-6 (Must):** Review screen displays store name, editable date capped at `today`, defaulted/clamped/fee badges, printed-total mismatch warning, possible-duplicate badges (pre-deselected against existing entries on that date), inline edit/add/remove item dialogs, partial-batch warning, and discard confirmation.
- **SCAN-7 (Must):** Saving writes all selected reviewed items atomically inside a single Room transaction (`addBatch`), refreshing catalog metadata once per distinct normalized name.
- **SCAN-8 (Must):** **Settings → Bill scanning (AI)** provides masked key status, **Set/Change/Test/Remove key**, inline exhaustive failure feedback, privacy note, and `GeminiScanModel` selection stored in DataStore (`scan_model`).
- **SCAN-9 (Should):** **Quick list / Voice** entry (`QuickListParser` in `domain/scan`) parses multi-item pasted or dictated notes offline (lines, semicolons, commas preserving thousands separators, bullets/numbering, leading/trailing INR prices, numeric and word quantities like `half`/`quarter`, and common units) directly into the `BillScanScreen` Review UI, defaulting to the selected calendar date (clamped to `today`) and surfacing unparsed segment counts. Works offline without an API key (typing or keyboard mic dictation). When a Gemini API key is configured, Quick list unlocks: (a) in-app **Speak with Gemini Live** dictation powered by `models/gemini-transcribe-live-1` over the `v1beta` `BidiGenerateContent` WebSocket (`SMART` mode, catalog `customVocabulary` up to 100 terms, `sourceText` seeding, separate live `interimInputTranscription` banner, full-buffer replacement on `inputTranscription`, `audioStreamEnd` Hybrid VAD flush, 9-minute safety auto-stop, and in-RAM 16 kHz PCM capture via `AudioRecord` with `RECORD_AUDIO` requested only on tap and never saved to disk), and (b) optional **Parse with AI** via `BillScanner.extractFromText` (`POST /v1/interactions`, `store: false`).
- **SCAN-10 (Should):** **Learned item aliases** stored locally in Room schema v6 (`item_aliases` table, additive `MIGRATION_5_6`, `ItemAliasRepository` / `OfflineItemAliasRepository`). `BillScanNormalizer` rewrites matching raw names to the learned canonical name (showing `"Matched from …"` in Review) and inherits a non-`Uncategorized` catalog category. Saving a reviewed bill automatically learns renamed selected items (best-effort). **Settings → Bill scanning (AI)** displays the learned count and a **Clear learned names** action; **Delete all data** also clears learned names.
- **SCAN-11 (Should):** **Bill Review bulk helpers**: each bill card offers **Select all / Unselect all** and **Set category** (`BulkCategoryPickerDialog`), applying the chosen category to selected items (or all items if none are selected).
- **SCAN-12 (Should):** Failed scan states show a **Try again** button (`scan_try_again`) that returns to the source picker.

## 6. Data model

Amounts are stored as 64-bit integer paise. Dates are stored as epoch days (`LocalDate.toEpochDay()`), not timestamps.

### `expenses`

| Field | Type | Notes |
| --- | --- | --- |
| `id` | INTEGER PK | Auto-increment |
| `entry_uid` | TEXT UNIQUE | UUID v4; generated on insert and preserved across export/import |
| `name` | TEXT | As entered, trimmed |
| `name_normalized` | TEXT | Lowercased (root locale), whitespace collapsed |
| `amount_paise` | INTEGER | > 0 |
| `expense_date` | INTEGER | Epoch day |
| `created_at` | INTEGER | Epoch millis |
| `updated_at` | INTEGER | Epoch millis |
| `category` | TEXT | Category name; never null, defaults to `Uncategorized` |
| `quantity_milli` | INTEGER NULL | Thousandths of `unit`; null when no quantity was recorded |
| `unit` | TEXT NULL | `kg`, `g`, `L`, `ml`, `piece`; null when no quantity |

### `shopping_items`

Device-only scratch list; not exported.

| Field | Type | Notes |
| --- | --- | --- |
| `id` | INTEGER PK | Auto-increment |
| `name` | TEXT | Trimmed, 1–80 chars |
| `amount_paise` | INTEGER NULL | Optional planned/actual price |
| `is_checked` | INTEGER | 0/1; checked items are converted to entries |
| `created_at` | INTEGER | Epoch millis, used for stable ordering |

Indexes on `expenses` (schema v5): `(expense_date)`, `(name_normalized)`, composite `(name_normalized, expense_date, created_at, id)`, and composite `(expense_date, category)`.

### `item_catalog`

Maintained transactionally for fast, ranked suggestions, global search, and last-price/category/unit memory without correlated subqueries. Rebuilt in a single pass via `upsertAll` (`rebuildCatalog()`) on import.

| Field | Type | Notes |
| --- | --- | --- |
| `id` | INTEGER PK | Auto-increment |
| `name` | TEXT | Latest display spelling |
| `name_normalized` | TEXT UNIQUE | Match key |
| `last_price_paise` | INTEGER | From latest entry by date, then creation time |
| `last_expense_date` | INTEGER | Date of that entry |
| `usage_count` | INTEGER | Number of entries; row removed at 0 |
| `last_used_at` | INTEGER | Epoch millis of latest write, for recency ranking |
| `last_category` | TEXT | NOT NULL DEFAULT `'Uncategorized'`; kept in sync on writes/renames/deletes |
| `last_quantity_milli` | INTEGER NULL | Thousandths of `last_unit` from the latest entry (schema v5) |
| `last_unit` | TEXT NULL | `kg`, `g`, `L`, `ml`, `piece` from the latest entry (schema v5) |

### `item_aliases` (schema v6)

Device-only learned mappings from normalized raw bill/list item names to the user's preferred canonical names; not exported to CSV and cleared on **Clear learned names** or **Delete all data**.

| Field | Type | Notes |
| --- | --- | --- |
| `raw_name_normalized` | TEXT PK | Normalized raw name from scan or quick list |
| `canonical_name` | TEXT | User-confirmed display spelling (up to 80 chars) |
| `updated_at` | INTEGER | Epoch millis of last confirmation |

### Settings

Stored in DataStore Preferences: `week_start` (MONDAY/SUNDAY), `theme` (SYSTEM/LIGHT/DARK), and an optional `monthly_budget_paise`.

### Derived values

No totals are stored. Day/week/month totals are computed with `SUM(amount_paise)` over inclusive date ranges and exposed as observable queries.

### Capacity target

Designed to stay responsive at 50,000 entries and 10,000 distinct items; tested at 20,000 entries.

## 7. Screens and navigation

```
Calendar (home, AppScreen.Calendar)
├── Day sheet (selected date)
│   ├── Add / Edit entry sheet (with Delete & Price history)
│   └── Price history sheet (Total / per-unit mode + axis labels)
├── Search items (AppScreen.Search)
│   └── Price history sheet
├── Shopping list (AppScreen.ShoppingList)
│   └── Edit item dialog / Clear confirmation
├── Settings (AppScreen.Settings)
│   └── Budget / Category rename & delete / Export & Import CSV / Delete all data / Updates / About
└── Date picker dialog
```

- Single-activity app, Material 3, typed `AppScreen` navigation with shared `navigateBackToCalendar()`, no bottom navigation.
- Add/edit are modal bottom sheets; the calendar remains visible behind them.
- The primary action is a FAB with **+** on the calendar, plus **Add item** inside the day sheet.
- Layout works from 320 dp width upward, in portrait; tablets use the same layout centered, with a max content width.
- Dark and light themes follow the system by default; all colors meet WCAG AA contrast.

## 8. Non-functional requirements

- **NFR-1 (Must):** Offline-first. The manifest requests no storage permission; `INTERNET` is used only for the user-initiated GitHub update check. CSV export/import use the system file picker/share sheet.
- **NFR-2 (Must):** Cold start under 2 seconds on a mid-range Android phone; month navigation under 100 ms; suggestions under 150 ms; scrolling at 60 fps.
- **NFR-3 (Must):** No background services, alarms, periodic update polling, or wake locks; negligible battery use.
- **NFR-4 (Must):** Accessibility: TalkBack labels include the date, total, and item count (e.g. "29 October, total ₹450, 3 items"); touch targets ≥ 48 dp; layouts tolerate 200% font scaling; no meaning conveyed by color alone.
- **NFR-5 (Must):** English (India) UI with all strings externalized. Item names accept any Unicode script.
- **NFR-6 (Must):** Android 8.0 (API 26) minimum; compile and target SDK 36 for v1. Future SDK bumps are handled centrally as part of the update checklist.
- **NFR-7 (Must):** No analytics, ads, tracking, or app servers. Network traffic is limited to the manual GitHub Releases update check and the update download the user starts; no spending data is sent. Android's system-level backup may copy app data off-device if enabled and disclosed.
- **NFR-8 (Must):** State survives configuration changes; selected date survives process death. In-progress editor drafts survive configuration changes where reasonable.
- **NFR-9 (Must):** Unit tests for totals, week/month boundaries, INR formatting, suggestion ranking, and update version/JSON parsing; database tests for catalog consistency and import dedupe; UI tests for launch, settings, add-entry, calendar, and add-sheet flows.
- **NFR-10 (Must):** Debug APK under 20 MB.
- **NFR-11 (Must):** Schema migrations are provided for every database version change; existing data is never dropped on upgrade.

## 9. Proposed technical approach

- **Language/UI:** Kotlin, Jetpack Compose, Material 3.
- **Persistence:** Room (KSP), integer paise, epoch days; DataStore Preferences for settings.
- **Async:** Coroutines and Flow; ViewModels expose `StateFlow` UI state.
- **Dates/money:** `java.time` (available from API 26); `BigDecimal` only while parsing/formatting input; `NumberFormat` with `Locale("en","IN")`. "Today" comes from an injectable provider.
- **Architecture:** Single `:app` module, MVVM + repository, manual dependency injection (small app; Hilt is unnecessary overhead). Packages: `data` (Room, CSV, backup, settings, update), `domain` (models, pure calculations, use cases), `ui/calendar`, `ui/entry`, `ui/settings`, `ui/theme`. UI depends on domain; data implements domain-facing repository interfaces.
- **Data evolution:** Exported Room schemas checked into the repo, migration tests, and a versioned CSV mapper. No destructive migrations.
- **Build:** Gradle Kotlin DSL, version catalog, latest stable Android Gradle Plugin and Kotlin, debug/release build types. Release signing config is supplied from outside the repo.
- **Testing:** JUnit4 + kotlin.test for domain logic; Robolectric for Room and Compose UI tests; update parsing/versioning tests. One command runs tests and lint.
- **Network:** No third-party network library. `HttpURLConnection` is used only by `GitHubUpdateChecker` and `ApkDownloader`, with timeouts and friendly failures.

## 10. Error handling and edge cases

- Amount `0`, negative, blank, more than 2 decimals, or above the per-entry cap → inline error; invalid values are never written.
- Name blank or whitespace only → inline error; input trimmed before saving.
- Future date → rejected in the picker and by validation.
- Duplicate fast taps on Save → only one entry created.
- Deleting an entry while its day sheet is open → list and totals update; undo restores both entry and catalog data.
- Editing an entry's name → both old and new catalog rows are recalculated; an unused old item is removed.
- Week spanning a month/year boundary → correct inclusion, verified by tests.
- Device date/timezone changes → entries keep their calendar dates; "today" uses the current local date on resume.
- Very large item names or amounts → truncated display with ellipsis, full text in the editor/detail.
- Empty database → no suggestions, zero totals, empty states everywhere.
- App killed mid-entry → no partial write is committed.
- Import file with a missing/incorrect header → rejected with a clear message; no data changes.
- Import file from a newer app version → rejected with an "update the app first" message; no data changes.
- Import file containing already-present entries → those rows skipped; counts shown.
- Import file with some invalid rows → valid rows imported, invalid rows listed with line numbers; re-importing the corrected file does not duplicate the already-imported rows.
- Import into a non-empty app → merge only; existing entries are never modified or removed.
- Delete all data → confirmation dialog offers an export first; afterwards the empty state is shown and suggestion history is gone.
- Update check offline/timeout → friendly "check your connection" message; no crash and no data changes.
- Update check rate-limited or server error → friendly retry message; no crash.
- No published releases → "No releases yet" message.
- Malformed release metadata → "unexpected response" failure rather than a broken dialog.
- Update available → release notes, **Download and install**, and the browser fallback.
- Download interrupted, oversized, checksum-mismatched, wrong package, older `versionCode`, or wrong signer → file discarded with a friendly message; nothing is installed.
- Install permission not granted → dialog explains, opens Android's "install unknown apps" setting, and continues after returning.
- Android installer unavailable or cancelled → the release page remains available; a verified cached APK can be retried without re-downloading.

## 11. Acceptance scenarios

| # | Scenario | Expected |
| --- | --- | --- |
| S1 | Add "Milk" ₹60 and "Bread" ₹40 on 29 Oct | Calendar cell shows ₹100; day total ₹100; week and month include ₹100 |
| S2 | Add an entry from a past date via calendar | Entry is stored on that date; selected day's totals and calendar update |
| S3 | Entries on 26 Oct and 1 Nov, Monday week start | Week containing 29 Oct totals both; October month total excludes 1 Nov |
| S4 | Edit an amount from ₹60 to ₹65 | Day/week/month totals increase by ₹5 immediately |
| S5 | Delete an entry | Totals decrease; snackbar Undo restores the entry and its suggestions |
| S6 | Type "mi" after having "Milk", "Amul Milk", "Millet" | "Milk" and "Millet" are prefix matches (ordered by usage, then recency); "Amul Milk" follows as a word-start match |
| S7 | Tap the "₹60 on 12 Oct" chip | Amount field becomes ₹60; name is unchanged |
| S8 | Type a brand-new name | No suggestion is required; save succeeds |
| S9 | Kill and reopen the app | All entries and totals persist |
| S10 | Switch week start from Monday to Sunday | Calendar columns shift; week total recalculates for the same selected date |
| S11 | Open a day with no entries | "No items on this day" empty state; totals ₹0 |
| S12 | Navigate to a future month | Next arrow is disabled; no future date can be added |
| S13 | Rotate the device with the add sheet open | Draft input and selected date survive |
| S14 | Export CSV | Valid CSV with `format_version,entry_uid,date,item,amount_inr,category,quantity,unit` header and all entries; amounts with 2 decimals |
| S15 | Enable 200% font size | Calendar and summary remain readable without clipped totals |
| S16 | 20,000 entries, type 2 letters | Suggestions in under 150 ms; scrolling stays smooth |
| S17 | Delete all data, then import the export taken beforehand | All entries, totals, and suggestions restored; no duplicates |
| S18 | Import the same file twice | Second import adds 0 entries and reports them as duplicates |
| S19 | Import a file with one invalid amount row | Valid rows imported; invalid row reported with its line number; totals reflect only valid rows |
| S20 | Import a file while entries already exist | New entries merge in; existing entries are untouched |
| S21 | Import a file with a newer `format_version` | Rejected with an "update the app" message; no data changes |
| S22 | Tap Check for updates when the latest release is `v1.0.0` and the app is 1.0.0 | "You're up to date" dialog; no install action |
| S23 | Tap Check for updates when `v1.9.1` is published and the app is 1.4.0 | Update dialog shows 1.9.1 and notes; Download and install verifies and opens Android's installer, and Open release page opens the browser |
| S24 | Tap Check for updates when the repository has no releases | Friendly "No releases yet" dialog |
| S25 | Tap Check for updates while offline or rate-limited | Friendly failure message with retry/close; no crash |
| S26 | Open Settings without tapping Check for updates | No network request is made |
| S27 | Download an update whose checksum or signing key does not match | File is discarded; friendly error; nothing is installed |
| S28 | Tap Download and install without install permission | App explains, opens the permission setting, and installs after returning |
| S29 | Open the By category card for a month with Dairy ₹100 and Snacks ₹20 | Shows Dairy ₹100 (2 items) then Snacks ₹20 (1 item), highest spend first |
| S30 | A month with only Uncategorized entries | By category shows Uncategorized with the month total and item count |

## 12. Assumptions

- **A1:** Single user, local-only, no login.
- **A2:** One entry = one item purchase line. There is no trip/receipt parent.
- **A3:** Week and month totals are calendar periods of the selected date, not rolling 7/30-day windows.
- **A4:** Weeks are Monday–Sunday by default; Sunday–Saturday is available in settings.
- **A5:** Currency is INR only, with Indian digit grouping.
- **A6:** v1 records name, amount, and date; categories were added in 1.2.0 and optional quantity/unit in 1.5.2. There is still no store or notes field.
- **A7:** Future-dated entries are not allowed.
- **A8:** Advertising, accounts, app servers, analytics, and cloud sync are out of scope permanently. The manual GitHub Releases update check and the update download the user starts are the only network features; Android's optional device backup is the only off-device data copy and is disclosed.
- **A9:** Primary use is a phone in portrait; tablets are supported but not optimized separately.
- **A10:** Distribution is a sideloaded APK for now; Play Store publication is a later decision.
- **A11:** Money values use paise precision; the UI accepts whole rupees and optional paise.
- **A12:** CSV is both the manual backup and the restore format; `entry_uid` makes re-imports idempotent.
- **A13:** The app never deletes data on its own. Only an explicit user action or clearing/uninstalling the app removes the local copy; Android system backup, if enabled, is best-effort and may restore it.
- **A14:** The app stays a single Gradle module for v1; package boundaries provide the seams for future growth.
- **A15:** `applicationId` and the final release signing key are fixed before the first build installed for real use; changing either breaks in-place updates.
- **A16:** The CSV `format_version` is 3 (category plus quantity/unit) and only increments when columns or their meaning change.
- **A17:** Updates are distributed as GitHub Releases with a signed APK and a `vX.Y.Z` tag. The app offers an in-app download/install path and retains the release page as the manual browser fallback.
- **A18:** Automatic update checks remain deferred until a separate privacy/UX decision. Manual in-app installation is implemented (ADR 0003).

## 13. Decisions and remaining questions

### 13.1 Confirmed decisions (29 October 2026)

| Topic | Decision |
| --- | --- |
| App identity | "Grocery Ledger"; `applicationId` / package `dev.groceryledger`; display name can change later without affecting updates |
| Implementation stack | Kotlin + Jetpack Compose |
| Entry structure | One flat entry per item (no trips) |
| Week definition | Monday–Sunday calendar week for the selected date; calendar month. Sunday start remains a setting. |
| Optional fields | Category, quantity and unit are optional; `Uncategorized` is the default category, and name, amount, and date are required |
| Backup and restore | CSV export and import. UID-based, idempotent merge; data persists until the user explicitly clears it. |
| Update strategy | Single module with layered/package seams; additive Room migrations with tests; versioned CSV; stable `applicationId` and signing key; one-command build/test. |
| Signing | 4096-bit RSA release key created before the first real install; keystore and credentials stored outside the repository |
| Language/currency | English (India) UI; INR with paise accepted and displayed when non-zero |
| Distribution | Sideloaded signed APK for v1; Play Store is a later decision |
| Update source | GitHub Releases (`/releases/latest`), manual check, semver tag; in-app download/install with checksum + signature verification, plus browser fallback; no background polling |

### 13.2 Remaining validation

| Item | Status |
| --- | --- |
| Physical-device visual and performance QA | Pending |
| Publish the first GitHub release (`v1.1.0` or later) | Done - `v1.9.1` is the latest published release with signed APK |
| End-to-end in-app update against a published newer release | Partial: verified on the emulator (1.4.0 → 1.5.0 and 1.5.0 → 1.5.2, data intact); the 1.4.0 → 1.5.2 upgrade on a physical device is pending |
| Optional Play Store publication | Not planned for v1 |

## 14. Recommended future enhancements

These are intentionally excluded from v1 but worth designing for:

1. **Category and monthly breakdown** — where the money went, not just how much.
2. **Home-screen widget / quick-add shortcut** — log a purchase in two taps.
3. **Shopping-list mode** — check items off while shopping, then convert the list into entries.
4. **CSV bulk editing / replace-all restore** — apply changes to existing entries by UID, or wipe and restore exactly. v1 import is merge-only for safety.
5. **Receipt photo attachment** — optional image per day or trip, stored locally.
6. **Weekly/monthly summary notification** — a local-only recap, if ever wanted.
7. **Optional automatic update check** — a daily check with a non-blocking notification; v1 is manual-only to keep the network policy explicit.

## 15. Maintainability and future updates

**Principle:** v1 stays a single-module app. Updateability comes from clear seams, tests, and data compatibility, not from premature modularization. Prefer simple, direct code and stable platform APIs; add abstraction only where a seam is already planned.

### 15.1 Architecture and code organization

- **MNT-1 (Must):** Clear package boundaries: `data` (Room, CSV, backup, settings, update), `domain` (models, calculations, use cases), `ui` (screens), and `ui/theme` (theme and shared components). UI code must not import Room entities; mapping happens at the data boundary.
- **MNT-2 (Must):** ViewModels depend on repository interfaces; Room and file access live in repositories. Dependencies are wired in one app container (manual DI), and Composables never query the database.
- **MNT-3 (Must):** Totals, week/month ranges, INR parsing/formatting, validation, and suggestion ranking are pure Kotlin with unit tests and no Android dependencies. A single injectable date provider supplies "today".
- **MNT-4 (Must):** Each screen has one immutable UI state object and a clear set of events. No shared mutable state; screen state survives configuration changes.
- **MNT-5 (Must):** One design system for colors, typography, spacing, and shared components. User-facing strings, plurals, dimensions, and colors live in resources; no hard-coded UI text.
- **MNT-6 (Must):** Keep one Gradle module until there is a measured need to split. The package boundaries above must make later extraction possible without a rewrite.

### 15.2 Data and format evolution

- **MNT-7 (Must):** Room schema JSON is exported and committed. Every schema version has a migration test, and destructive migrations are prohibited.
- **MNT-8 (Must):** Schema changes are additive: nullable/defaulted columns or new tables, with existing rows preserved. Totals stay derived and the item catalog stays rebuildable.
- **MNT-9 (Must):** New item metadata (category, store, quantity/unit, notes) can be added as optional fields without changing entry math; the amount remains authoritative.
- **MNT-10 (Must):** CSV is versioned via `format_version` (starting at 1). Import supports all older versions, rejects newer versions with a clear "update the app" message, ignores unknown columns, and always preserves `entry_uid`.
- **MNT-11 (Must):** Settings keys are stable; missing or unknown values fall back to defaults. Changing a setting never rewrites existing entries.
- **MNT-12 (Must):** CSV mapping lives in one place and is covered by round-trip tests. Adding a CSV column touches the mapper and tests, not the UI.

### 15.3 Build, release, and upgrade path

- **MNT-13 (Must):** `applicationId` is finalized before the first release and never changes. In-place updates require the same package, a higher `versionCode`, and the same signing key.
- **MNT-14 (Must):** The release keystore is stored outside the repository and backed up securely. Losing it permanently prevents in-place updates. The first build installed for real use must already use the final signing key; switching from debug to release signing later requires an uninstall (and data restore via CSV).
- **MNT-15 (Must):** `versionCode` increases with every release; `versionName` follows semantic versioning; each release gets a short changelog entry and a git tag.
- **MNT-16 (Must):** Dependency and SDK versions are centralized in a Gradle version catalog; dependencies stay minimal and stable. The Gradle wrapper is committed for reproducible builds, and Android SDK bumps happen in one place.
- **MNT-17 (Must):** Debug and release build types are configured. Release builds are signed (once the keystore exists) and install over the previous release without data loss. The app checks GitHub Releases manually and can hand a verified APK to Android's installer, with the release page retained as a fallback.
- **MNT-18 (Must):** One command builds and tests the app (e.g. `gradlew build`); Android Lint passes with no errors. CI is optional but easy to add.
- **MNT-19 (Must):** No feature flags or remote config in v1 (offline). New features are additive and must not require rewriting the calendar, entry, or totals core.

### 15.4 Documentation and regression safety

- **MNT-20 (Must):** README covers setup, build/test commands, package map, architecture, and release steps. Significant decisions get a short ADR.
- **MNT-21 (Must):** Tests cover totals, week/month boundaries, INR formatting, validation, suggestion ranking, CSV round-trip, and database migrations. Every fixed bug gets a regression test where practical.
- **MNT-22 (Must):** New screens follow existing UI patterns and continue to meet accessibility and localization requirements. This requirements document is updated when behavior changes.

### 15.5 How planned features slot in

| Future feature | Seam already provided |
| --- | --- |
| Per-item price history (done) | Entries already store item, amount, and date; history is one indexed query plus a pure stats calculator. |
| Categories | Add an optional field/table; totals stay amount sums; filtering is additive. |
| Monthly budget (done) | Reads the existing month total; settings only, no schema change. |
| Quick-add chips (done) | Reuses the suggestion repository and add sheet; no schema change. |
| Unit price (done) | Optional quantity/unit columns on entries and CSV v3; amount stays authoritative. |
| Home-screen widget | Reads through a repository/use case; does not touch calendar UI. |
| New CSV fields | Version bump; older app versions reject safely; mapper localized. |
| Automatic update check | `GitHubUpdateChecker` is isolated; add a setting and a non-blocking notification without touching core data. |

### 15.6 Checklist for a future change

When adding a feature or field:

1. Update this document; add an ADR if the decision is significant.
2. Add the database change as a migration (nullable/defaulted) and a migration test; never drop existing data.
3. Keep business rules in `domain` and add unit tests before wiring UI.
4. If the change affects CSV, bump `format_version`, keep importing older versions, and add round-trip tests.
5. Update the README/changelog, then run the full build, lint, and tests.
6. Ship with the same `applicationId` and signing key, increment `versionCode`, and verify the update installs over the previous version with data intact.

## 16. Definition of done (v1)

- All **Must** requirements implemented and verified where device testing is not required.
- Unit, database, CSV, bill-scanner, quick-list, alias, update, download-verification, and UI tests pass (**225 JVM tests across 34 suites (33 test files)**, **11 instrumentation tests**, and **10 black-box AVD tests across 3 suites**); totals, week/month boundaries, suggestion ranking, import dedupe, CSV versioning, category rename/delete/filtering, monthly category totals & % share, recent-item chips, price history & unit-price mode, global item search, budget, unit prices, editable shopping list & converter & auto-prices, widget provider & shortcuts, bill scan normalization/API/keystore/media/UI flows, quick-list parsing, learned aliases, bulk review helpers, update parsing/version comparison (HTTPS/host validation), release-note formatting, APK checksum/size/cleanup handling, entry-sheet state & refocus, large-font dot indicator, and UI smoke flows are covered.
- `gradlew build` succeeds, CI (`.github/workflows/ci.yml`) runs `:app:testDebugUnitTest` and `:app:lintDebug` on push/PR to `main`, and Android Lint reports **0 errors (29 warnings)**.
- Room schema JSON (`1.json`–`6.json`) is checked in and `GroceryDatabaseMigrationTest` covers `1→2`, `2→3`, `3→4`, `4→5`, `5→6`, `1→5`, and chained `1→6`.
- UI code imports no Room entities; totals/date/formatting logic is unit-tested and independent of Android.
- No hard-coded user-facing strings or colors; shared components and the design system are used.
- Manual QA on at least Android 8, 12, 14, and 16 (emulator acceptable for older versions) is complete.
- `INTERNET` exists only for the manual GitHub update check/download; `REQUEST_INSTALL_PACKAGES` exists only for the in-app installer handoff; no crashes in add/edit/delete/undo/import/update-check flows.
- Update check handles up-to-date, available, no-releases, offline, rate-limited, and malformed responses. In-app install refuses a bad checksum, wrong package, older version, or different signer.
- Fresh install → add entries → kill app → reopen: data intact.
- Export → delete all data → import the export: all entries, totals, and suggestions restored; importing again adds nothing.
- Importing an older-format CSV works; importing a newer format is rejected without changing data.
- No data is removed without an explicit user action.
- APK installs on a clean device and meets the size/performance targets.
- README, architecture notes, knowledge graph, and release steps exist.
- `applicationId`, versioning, and release signing are configured according to MNT-13 to MNT-17; the first build installed for real use is signed with the final key.
- For every release after v1: install it over the previous release, verify existing data survives, and record the changelog and tag.
- A GitHub release is published only with a signed APK, matching `vX.Y.Z` tag, and the same key/package.
- This document is updated to reflect any decisions made during implementation.

## 17. Implementation status matrix (24 December 2026)

**Status values:** **Done** = implemented and verified where automated verification is possible; **Partial** = implemented but a manual/device or deferred sub-item remains; **Pending** = not done; **Deferred** = intentionally out of v1.

### 17.1 Functional requirements

| Requirement | Status | Evidence / remaining work |
| --- | --- | --- |
| CAL-1..CAL-8 | Done | Calendar grid, per-day totals (dot indicator at large font), horizontal month swipe, month navigation, Today, adjacent days, future-date blocking, summary card, day sheet. |
| CAL-9 | Deferred | Optional spend-intensity shading not implemented. |
| DAY-1..DAY-6 | Done | Day header, item rows, exact total, empty state, add/edit, scroll handling. |
| ENT-1..ENT-11 | Done | Add/edit/delete/undo, save-and-add-another refocus, validation, discard prompt (`isDirty` includes quantity/category/date), date rules, duplicate-tap guard. |
| SUG-1..SUG-9 | Done | Debounced suggestions, ranking, last price/date/unit price, chip fills name + price + category + quantity/unit, normalization, offline behavior, catalog cleanup. |
| SUG-10 | Done | Up to five recent-item chips under an empty name field; one tap fills name, last price, last category, and last quantity/unit. |
| TOT-1..TOT-10 | Done | Exact paise sums, Monday/Sunday weeks, calendar months, Indian formatting (incl. `₹1L`/`₹1Cr` rollover and safe negative formatting), empty zero, local-date semantics, midnight refresh. |
| SET-1..SET-8 | Done | Week start, theme, CSV export/import (25 MB cap, `"wt"` overwrite), delete all (keeps categories & shopping list), about/privacy, INR, manual update check with HTTPS/host validation, in-app install, and browser fallback. |
| DAT-1..DAT-10 | Done | Local persistence, auto backup, transactional catalog (single-pass `rebuildCatalog()`), versioned CSV v3, UID merge (`insertIgnore`/`insertAllIgnore`), preview/errors, restore, no expiry. |
| UPD-1..UPD-5, UPD-7..UPD-9 | Done | Manual GitHub Releases check (HTTPS + trusted GitHub hosts), semver comparison, notes + Download and install + browser fallback, checksum/package/version/signature verification (API 28+/33+ null-safe rotation checks), startup stale cache cleanup, friendly failures, release policy, scoped permissions. |
| UPD-6 | Deferred | Optional automatic daily check; checks remain manual-only. |
| CAT-1..CAT-8 | Done | Category column + `categories` table (schema v2, canonical `Locale.ROOT` matching), presets, editor chips with "+ New category", day-sheet label, CSV v2/v3 with v1 import, Settings rename/delete with entry/catalog reassignment, clickable monthly category totals card with % share. |
| CAT-9 | Done | Filter chips and clickable **By category** rows narrow day/week/month totals, calendar day totals and the day sheet to one category; rename/delete keeps the filter valid. |
| PRICE-1..PRICE-7 | Done | Item history sheet with latest/previous price, amount + percent change, average/low/high/count, Total / per-unit mode (`UnitPriceHistory`), trend chart with Compose axis labels, purchase list and tap-to-edit; name-normalized query, 500-point cap. |
| BUD-1..BUD-4 | Done | Optional DataStore budget, Settings set/change/clear (decimal keyboard), progress card with remaining/over amount, pure `BudgetProgress` tests. |
| UNIT-1..UNIT-6 | Done | Optional quantity (overflow-guarded) + unit on entries (schema v3), normalized ₹/kg, ₹/L, ₹/piece preview and display, CSV v3 with v1/v2 import, migration test. |
- **SHOP-1..SHOP-4** | Done | Device-only shopping list (schema v4) with add, catalog autocomplete chips, edit dialog, check/delete/clear confirmation, and atomic conversion of checked priced items (inheriting latest category) into today's entries. |
| **SHOP-5** | Done | Auto-fills last paid catalog price (`latestPriceFor`) on add/check-off, muted `"Tap to add price"` hint, checked priced count + total on **Add checked**. |
| WIDGET-1..WIDGET-3 | Done | Home-screen widget with today's total, light/dark green palette resources, `try/finally` `pendingResult.finish()`, and a quick-add action; refreshes on app pause and every 30 minutes. |
| WIDGET-4 | Done | Widget **Scan bill** button (`ACTION_OPEN_BILL_SCAN`) plus static launcher shortcuts (`res/xml/shortcuts.xml`: **Scan bill**, **Add item**, **Shopping list**). |
| SRCH-1..SRCH-3 | Done | Global `ItemSearchScreen` from calendar top bar searches `item_catalog` and opens `PriceHistorySheet` (returning to search on close; switching to Calendar on edit). |
| SCAN-1..SCAN-8 | Done | Opt-in Bill & Blinkit Order Scanner (`domain/scan`, `data/scan`, `ui/scan`, `ScanCoordinator`), Share Sheet `ACTION_SEND`/`ACTION_SEND_MULTIPLE`, `store: false` Gemini `v1/interactions` + manual `Test key`, Keystore-encrypted `gemini_key.enc` outside `datastore/` backup allowlist, immediate `scan_tmp/` cleanup + startup sweep, Indian date & fee filtering, Review duplicate detection & atomic `addBatch`. |
| SCAN-9..SCAN-12 | Done | Offline `QuickListParser` + opt-in **Speak with Gemini Live** (`gemini-transcribe-live-1` `v1beta` WebSocket `SMART` mode with catalog vocabulary, `sourceText`, interim preview, in-RAM `AudioRecord`) + optional Gemini `extractFromText`, Room v6 `item_aliases` (`MIGRATION_5_6`, auto-rewrite/category inheritance/learning, Settings count & Clear), Review bulk Select/Unselect all & Set category, and **Try again** on failed scans. |

### 17.2 Non-functional requirements

| Requirement | Status | Evidence / remaining work |
| --- | --- | --- |
| NFR-1 | Done | Offline core; INTERNET only for the update check/download; REQUEST_INSTALL_PACKAGES only for the installer; no storage permission. |
| NFR-2 | Partial | Targets defined; composite `expenses` indices and catalog metadata eliminate correlated subqueries (schema v5); physical-device timing not measured. |
| NFR-3 | Done | No background services, alarms, polling, or wake locks. |
| NFR-4 | Partial | Content descriptions, 48 dp targets, large-font `DayCell` dot indicator, scalable layouts implemented; TalkBack/200% font device QA pending. |
| NFR-5 | Done | All strings externalized; Unicode names accepted. |
| NFR-6 | Done | minSdk 26; compile/target SDK 36. |
| NFR-7 | Done | No analytics/ads/servers; manual GitHub check plus user-started APK download; backup disclosed. |
| NFR-8 | Partial | Selected date and `AppScreen` survive process death; editor draft survives configuration changes but not process death. |
| NFR-9 | Done | **236 JVM tests across 35 suites (34 test files)**, **11 instrumentation tests**, and **10 black-box AVD tests across 3 suites**. |
| NFR-10 | Done | Release 1.9.1 APK **~1.95 MB** with R8 minification and resource shrinking (down from ~7.80 MB); debug under 20 MB. |
| NFR-11 | Done | Migration policy and exported schemas (`1.json`–`6.json`) in place; `1→2`, `2→3`, `3→4`, `4→5`, `5→6`, `1→5`, and `1→6` all pass. |

### 17.3 Maintainability requirements

| Requirement | Status | Evidence / remaining work |
| --- | --- | --- |
| MNT-1..MNT-6 | Done | Layer/package separation (`UpdateCoordinator`/`BackupCoordinator`, `SettingsDialogs`/`UpdateDialogs`, typed `AppScreen`), repository interfaces, pure domain, manual DI, design system, single module. |
| MNT-7 | Done | Schema JSON (`1.json`–`6.json`) exported; migrations `1→2`, `2→3`, `3→4`, `4→5`, `5→6`, `1→5`, and `1→6` are covered by instrumentation tests. |
| MNT-8..MNT-13 | Done | Additive policy, single-pass rebuildable catalog, versioned CSV v3, stable settings keys, UID stability, stable applicationId, signed release. |
| MNT-14 | Done | Release keystore outside the repo; first real install should use the final release-signed APK. |
| MNT-15 | Partial | versionCode 18 / versionName 1.9.1 / changelog present; git tags managed on release commits. |
| MNT-16 | Done | Version catalog and wrapper committed. |
| MNT-17 | Done | Debug/release variants; R8-shrunk signed release builds (~1.95 MB for 1.9.1); manual update check; verified in-app download/install plus browser fallback. |
| MNT-18 | Done | One-command tests/lint/build; **0 lint errors (29 warnings)**; CI workflow `.github/workflows/ci.yml` runs `:app:testDebugUnitTest` and `:app:lintDebug` on push/PR to `main`. |
| MNT-19 | Done | No feature flags or remote config; additive seams. |
| MNT-20 | Done | README, architecture, ADRs, release guide, AGENTS.md, knowledge graph. |
| MNT-21 | Done | **236 JVM tests (35 suites / 34 files)** + **11 instrumentation tests** + **10 AVD black-box tests (3 suites)**. |
| MNT-22 | Partial | Patterns followed; physical-device accessibility QA pending. |

### 17.4 Acceptance scenarios

| Scenario | Status | Evidence / remaining work |
| --- | --- | --- |
| S1 | Partial | Add-entry UI flow tested; calendar cell/summary rendering not asserted on device. |
| S2 | Partial | Past-date add path implemented; manual UI check pending. |
| S3 | Done | Week/month range and repository total tests. |
| S4 | Partial | Edit path implemented; manual UI check pending. |
| S5 | Partial | Repository delete/restore test; snackbar undo UI manual. |
| S6 | Done | SuggestionRanker tests. |
| S7 | Partial | Price chip implemented; manual UI check pending. |
| S8 | Partial | Free-text save path implemented; manual UI check pending. |
| S9 | Partial | Repository/activity persistence tested; real kill/reopen manual. |
| S10 | Partial | Week-start date math tested; settings switching manual. |
| S11 | Partial | Empty-state implementation; manual check. |
| S12 | Partial | Future-date/next-arrow logic; manual check. |
| S13 | Partial | ViewModel state retention; rotation manual. |
| S14 | Done | CSV writer/parser tests; file-picker UI manual. |
| S15 | Partial | 200% font pass on the emulator; the budget card, shopping list fields and month title were fixed in 1.5.2. Physical-device check pending. |
| S16 | Partial | 19,697-entry import on the emulator: cold start 1.7 s vs 1.2 s empty, frame times unchanged. Physical-device check pending. |
| S17 | Done | CSV round-trip + repository import/rebuild tests. |
| S18 | Done | CSV duplicate test. |
| S19 | Done | CSV invalid-row test. |
| S20 | Done | CSV merge/repository import test. |
| S21 | Done | Newer-format rejection test. |
| S22 | Partial | Version comparison logic tested; live GitHub/UI manual. |
| S23 | Partial | Release parsing/update-available logic tested; downloader/checksum tests pass; live GitHub download + installer needs a published newer release. |
| S24 | Partial | 404/no-release handling implemented; live check manual. |
| S25 | Partial | Failure mapping implemented; offline/rate-limit UI manual. |
| S26 | Partial | Code only contacts network on tap; manual verification pending. |
| S27 | Partial | Checksum/size unit tests pass; package/version/non-APK checks pass on device; a wrong-signer APK is rejected by the implemented comparison but needs a second signed fixture for a direct test. |
| S28 | Partial | Permission flow implemented; manual device check pending. |
| S29 | Done | Repository aggregation test plus the expandable-card Compose test. |
| S30 | Done | Uncategorized is included by the same aggregation and labelled in the card. |

### 17.5 Automated test inventory

Current automated test inventory (**236 JVM tests across 35 suites / 34 test files**, **11 instrumentation tests**, **10 black-box AVD tests across 3 suites**, `lintDebug` **0 errors (29 warnings)**, R8 release APK **~1.95 MB**):

| Test suite | Tests |
| --- | --- |
| AddEntryUiTest | 3 |
| BillMediaPreprocessorTest | 9 |
| BillScanNormalizerTest | 9 |
| BillScanUiTest | 14 |
| BudgetUiTest | 4 |
| CalendarUiTest | 5 |
| CategoryFilterUiTest | 3 |
| CsvBackupTest | 13 |
| GeminiBillScannerTest | 9 |
| GeminiKeyStoreTest | 9 |
| GeminiLiveTranscriberTest | 8 |
| ItemAliasRepositoryTest | 4 |
| OfflineExpenseRepositoryTest | 30 |
| QuickListParserTest | 9 |
| ShoppingListRepositoryTest | 3 |
| ApkDownloaderTest | 8 |
| GitHubReleaseParserTest | 7 |
| ReleaseNotesTest | 5 |
| VersionComparatorTest | 3 |
| BudgetProgressTest | 4 |
| DateRangesTest | 8 |
| PriceHistoryCalculatorTest | 13 |
| UnitsTest | 6 |
| MoneyTest | 6 |
| ShoppingListConverterTest | 4 |
| SuggestionRankerTest | 5 |
| EntrySheetStateTest | 7 |
| GroceryWidgetProviderTest | 2 |
| ItemSearchUiTest | 4 |
| LargeFontLayoutTest | 3 |
| MainActivityTest | 5 |
| PriceHistorySheetTest | 4 |
| ShoppingListScreenTest | 5 |
| ShoppingListUiTest | 4 |
| UnitPriceUiTest | 1 |
| **Total (35 suites / 34 files)** | **236** |

Instrumented (`app/src/androidTest`, **11** tests): `GroceryDatabaseMigrationTest` (7) covers `1→2`, `2→3`, `3→4`, `4→5`, `5→6`, `1→5`, and chained `1→6`; `ApkVerifierTest` (4) covers package, version, signature acceptance, and non-APK rejection against the installed APK.

Black-box AVD automation (`grocery_ledger_avd_aehd_automation`, **10** tests across 3 suites): `AppSmokeTest` (2), `AddEntrySheetTest` (4), `FeatureFlowsTest` (4).

### 17.6 Remaining work

1. Manual device QA: visual layout, TalkBack, 200% font, performance, install-over-update, and the in-app permission/installer dialogs.
2. ~~Publish the first GitHub release with the signed APK~~ - done: `v1.9.1` is the latest published release. Next: verify the 1.4.0 → 1.5.2 upgrade with **Download and install**.
3. Optional: automatic update checks, spend-intensity shading.
