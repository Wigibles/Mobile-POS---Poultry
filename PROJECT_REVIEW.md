# Project review — Alyn's Poultry Supply POS

Reviewed 24 December 2026 · working tree at `22a5688` (1 commit ahead of `origin/main`)

**Verdict:** This is a feature-rich POS (sales, variants, utang tracking, employee cash-outs, capital-recovery reports, offline queue, Google Sheets export) and it compiles. I would **not put live business data into it yet**: the Firestore backend is open to the internet, "Delete All Data" breaks the Sheets export for future sales, and stock/reporting figures can silently be wrong.

No source files were changed for this review. A read-only probe of the live Firestore was made (detailed below); no writes were attempted.

> **Status update — 25 Dec 2026:** The backend has since been migrated to Supabase. The Firestore-specific
> access-control, stock, idempotency and clear-all/Sheet-id issues described below are addressed in the
> new implementation (see [SUPABASE_SETUP.md](SUPABASE_SETUP.md) for the security model and §11 for what
> remains open: reporting definitions, the 3k/10k read caps, receipt/history quirks and the Apps Script
> endpoint). This document is kept as the pre-migration review.

---

## What I ran

| Check | Result |
|---|---|
| `gradlew testDebugUnitTest` | **FAIL — 21 tests, 19 passed, 2 failed** (details in "Tests and build" below) |
| `gradlew lintDebug` | Pass — 60 warnings, 0 errors (mostly dependency-version notices and `DefaultLocale`) |
| `gradlew assembleDebug` | Pass — 26.4 MB debug APK produced |
| `gradlew assembleRelease` | Blocked — `my-upload-key.jks` does not exist (expected local prerequisite, not a code failure) |
| Live Firestore probe | Unauthenticated `GET` of one `products` document returned **HTTP 200** |
| GitHub repo | **Public** (`private:false`), and the Sheets URL / spreadsheet ID are in it |

The release APK builds as far as packaging; it only lacks the signing keystore and password environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`).

---

## P0 — fix before using real business data

### 1. Anyone on the internet can read — and by the rules, change — everything

`firestore.rules` says this itself at lines 12–23. Every collection has `allow read: if true`, including `settings/{id}` (lines 123–129) where the admin and cashier PINs are stored in plain text. Products, transactions, transaction items, cash-outs, borrows and expenses all have `allow delete: if true`; products also allow unauthenticated create/update. There is no Firebase Auth in the app and the `firebase-appcheck-recaptcha` dependency is never initialised or enforced.

Verified live: using the client API key from `app/google-services.json`, an unauthenticated Firestore REST GET of `products` (pageSize 1, field `id` only) returned HTTP 200 with a document. I did not attempt a write. The permissive writes above come from the checked-in rules, and the live read is consistent with them being deployed.

The GitHub repository is public (`api.github.com/repos/Wigibles/Mobile-POS---Poultry` → `"private": false`), and `origin/main` already contains the Apps Script URL in `MainActivity.kt:63` and the spreadsheet ID in `sheets-sync.gs:16`. `sheets-sync.gs` is meant to be deployed with access "Anyone" and has no shared secret: any POST can add fake rows, change a sale's status (`handleStatusUpdate`, line 125) or run `cleanup_duplicates` (line 298) to delete rows. (I could not reach the Apps Script endpoint from this environment, so that part is from source, not a live test.)

The role split is a UI gate only: the PIN comparison is in `POSViewModel.kt:172-189`, the admin Inventory tab is hidden in `MainActivity.kt:177-189`, and the default PINs are `1234` / `0000` (`Entities.kt:52-55`) if the `settings/auth` doc is missing.

**What to do:** enable Firebase Auth and write real rules (only authenticated users; admin-only deletes/edits; nobody reads PINs), and/or enforce App Check. Stop treating the PIN as security; rotate it, and plan to invalidate/redeploy the Apps Script URL with a shared secret and `LockService`. Assume anything previously stored has been exposed.

### 2. "Delete All Data" silently breaks all future Google Sheets sync

`FirestoreRepository.clearAllData()` (lines 811–826) deletes the transaction data **and the `counters` documents**, but it does not touch the Google Sheet. The Apps Script de-duplicates rows by `Tx ID` (`sheets-sync.gs:81-89`).

After a wipe, IDs restart at 1. New sale #1 is sent to the Sheet, the script finds the *old* row with Tx ID 1 and answers `duplicate:true`; `SheetSyncManager` treats that as success and drops the queue entry, so the new sale is never added. A later "Mark as Paid"/"Void" for the new sale then updates the *old* row instead. "Resync to Sheets" has the same collision. The same ID reuse can happen if a wipe fails part-way after counters are deleted (delete runs in chunks), and if counters are ever lost for any other reason.

**What to do:** never reuse counter IDs. Use an immutable unique ID (e.g. a client-generated UUID / Firestore auto-ID) for transactions, or clear the Sheet's `Tx ID` column as part of the wipe, or version the Sheet instance. This needs an integration test.

### 3. Stock can become silently wrong

- **No availability check.** The only use of `supplyCount` outside Inventory is a display line in the variant picker (`POSScreen.kt:494-503`). `finalizeTransaction` (`POSViewModel.kt:392-435`) never checks it, and `applySupplyChange` explicitly accepts stock going negative (`FirestoreRepository.kt:772-794`). The UI lets you sell any quantity, and the cart is not counted.
- **Editing a product overwrites concurrent sales.** `startEditProductForm` snapshots `supplyCount` into a text field (`InventoryScreen.kt:112-117`); Save passes that absolute value back (`InventoryScreen.kt:841-849`) and `updateProduct` writes the whole product document (`FirestoreRepository.kt:418-436`). If another device sells while the form is open, saving the edit restores the old stock number and loses those deductions.
- **Offline sales do not reserve stock in the UI.** The `PendingEntities.kt:14-16` comment claims the queue supports an "effective" stock level, but no code computes it; pending quantities are not subtracted from `supplyCount` until the sale syncs.
- The same absolute-write pattern means a product edit racing a sale can overwrite the `FieldValue.increment` deduction.

**What to do:** make the stock check + decrement one Firestore transaction against the server value; treat a manual stock edit as a deliberate delta through an atomic operation, not as a field rewritten with the whole product; show available stock minus cart/pending quantities. Decide whether selling below zero is allowed; if yes, make it an explicit, visible exception rather than the default.

### 4. Offline sync can duplicate sales and double-deduct stock

`if (_isOfflineSyncing.value) return ...; _isOfflineSyncing.value = true` (`FirestoreRepository.kt:567-568`) is a non-atomic check-then-set. Two syncs are kicked off at startup (`init` collects `onReconnected`, which immediately emits the current online state, and a separate coroutine calls `syncEverything()` immediately — lines 110–126). Both can pass the guard, read the same pending rows, allocate different IDs and commit the same sale twice.

Separately, a successful sync is `commitTransaction(...)` followed by `pendingDao.deleteById(...)` (`FirestoreRepository.kt:571-590`). If the process dies or the Room delete fails between those, the next run re-submits the pending sale with a new ID — another duplicate and another stock deduction. There is no idempotency key.

**What to do:** guard with a `Mutex` or `compareAndSet`; make replay idempotent (give each queued sale a client-generated stable document ID and `set()` it, or track a synced marker in the same transaction). Also ensure the ViewModel's `syncNow()` cannot run beside the background sync.

---

## P1 — reporting and sync

### 5. The "profit" numbers disagree, and "All Time" is not all time

- Dashboard "Net Income" and "Period Expenses" (`DashboardScreen.kt:198-223`) use `dashboardRangeStats` (`POSViewModel.kt:804-838`). Its "expenses" are **only `cashOutEntries`** (employee cash-outs) — store/operational expenses are ignored — and its sales include **UNPAID** orders. So a day with a large feeds purchase shows the same "Net Income" as a day without it.
- The Store Operational report (`POSViewModel.kt:1101-1110`) subtracts store + employee expenses but still counts UNPAID sales as "Gross Sales"/"Profit this period".
- The FIFO capital-recovery view (`POSViewModel.kt:1345-1358`) uses only PAID transactions, dated by `settledTimestamp`.
- So the same shop can show three different profit figures on three screens.

Also, `transactions` is capped at the newest 3,000 records (`cloudTransactions`, `FirestoreRepository.kt:171-181`, constants 916–920). Dashboard, history, the operational report and "All Time" all read that flow, so after ~3,000 sales "All Time" silently becomes "the last 3,000" and totals/charts are wrong. There is no pagination.

The order number shown in History is computed from the *filtered* list (`TransactionsScreen.kt:101-143`; shown at line 818), so filtering by unpaid/customer/date renumbers orders and no longer matches the order number written to Sheets.

**What to do:** pick one definition (cash basis vs accrual) and label it; show unpaid sales separately; use the same expense set everywhere. Use server-side aggregation/count or paged queries for all-time totals. Compute daily order numbers from the full day's list before applying filters.

### 6. Sheets export can silently drop entries

`SheetSyncManager` reports success for any HTTP 2xx (`SheetSyncManager.kt:200-206`), but the Apps Script catches errors and returns HTTP 200 with JSON `{ success:false, … }` (`sheets-sync.gs:39-46`). A server-side failure therefore deletes the queued row and the sale is never exported. `handleStatusUpdate` also returns `success:true, updated:false` when the row isn't found (`sheets-sync.gs:136-140`) — the client treats that as success too. That happens naturally if a sale is marked paid before the background `dailyOrderNumber` query has inserted its Sheet row (`FirestoreRepository.kt:553-560`, `642-649`).

Other gaps: deleting a transaction (`FirestoreRepository.kt:729-755`) never removes or corrects its Sheet row; `resyncAllToSheets` (`FirestoreRepository.kt:655-698`) fires one HTTP POST per row concurrently via `enqueueSheetEntry` (`SheetSyncManager.kt:53-62`), and the Apps Script does a read-check-insert without `LockService`, so a large resync can race itself and create duplicates (or hit Apps Script quotas).

**What to do:** parse and check the JSON `success`/`updated` flags; retry transient failures; queue resync sequentially; add a row-level lock in the script; send VOIDED/deleted state there too.

### 7. Receipts ignore custom prices

`generateReceiptPdf` prints each line as `item.variation.price * item.quantity` (`POSScreen.kt:1315`) instead of `item.unitPrice * item.quantity`. Any sale with a manual/custom price prints line totals that don't match the total actually charged. The receipt also prints *now* as its date (line 1285–1287), not the sale time, and has no transaction/order id.

**Smaller code-level issues**

- The variant picker accepts negative custom prices (`POSScreen.kt:630-643`), while the cart's edit dialog requires `>= 0` (`POSScreen.kt:1218-1222`). Validate finite, non-negative amounts in the ViewModel/repository too.
- "Manage PINs" accepts any text, length and matching admin/cashier PINs (`DashboardScreen.kt:1534-1558`); login caps entry at 8 chars and uses a numeric keypad (`LoginScreen.kt:128-132`), so a non-numeric PIN saved there can lock the shop out. `updatePins` itself has no role check.
- `AppDatabase` uses `fallbackToDestructiveMigration()` (`AppDatabase.kt:35`). The queue only holds *unsynced* records — the comment's "safe" is wrong: a future schema change silently deletes unsynced sales/expenses.
- `allowBackup="true"` with default backup rules can restore the admin session (DataStore) onto another device.
- Unused dependencies/boilerplate: Retrofit, OkHttp, Moshi, `firebase-ai`, App Check and `.env.example`'s Gemini key are not used anywhere in `src/main`; `DashboardScreen` collects `dashboardStats`/`todayExpenseTotal` without using them. This is APK weight/attack surface and maintenance noise.

---

## Tests and build

- **2 failing tests** (the run was not green before any change by me):
  - `DashboardScreenshotTest.dashboard_screenshot` — NPE: the mocked `FirestorePOSRepository` returns `null` from `getNetworkMonitor()`, which `POSViewModel` dereferences at construction (`POSViewModel.kt:39`).
  - `ExampleRobolectricTest` — expects the template string "My Application"; the app name is now "Alyn's Poultry Supply".
- The 19 tests that pass are almost all pure calculation tests (`OperationalReportSummaryTest`, `ProductEmojiTest`, etc.). There are **no tests** for the repository, sync, stock, Firestore rules, or the Apps Script endpoint — the areas where the bugs above live.
- Lint: 60 warnings, 0 errors. Most are "newer version available" and 7 `DefaultLocale` warnings from `String.format` without a locale. `targetSdk = 36` is flagged as not the newest.
- The README's signing step ("remove `signingConfig = ...debugConfig...`") is stale; the build file uses a `release` config requiring `KEYSTORE_PATH` / `STORE_PASSWORD` / `KEY_PASSWORD`. `isMinifyEnabled = false` for release.
- The local branch is one commit ahead of `origin/main` (unpushed) — just an FYI.

## Suggested order of work

1. **Lock down access now** (Auth/App Check + rules, rotate PINs, give the Apps Script a secret and lock); take real data off the current rules.
2. **Fix ID reuse / Delete-All-Sheet collision** and make transaction IDs immutable.
3. **Fix stock**: atomic check/decrement, don't overwrite stock from the product edit form, reflect cart/pending stock.
4. **Make offline sync single-flight and idempotent**.
5. **Correct the two profit definitions, the 3,000-row cap and History order numbers**, then Sheets response handling, receipts, validation.
6. Repair the two tests, add tests for the above, then configure release signing and produce a signed build.

## Caveats

- The live probe was read-only and returned product metadata (`id`) only; no customer, transaction or PIN data was retrieved. Write permissiveness is inferred from the checked-in rules, not live-tested.
- I did not run the app on a device/emulator, so UI-flow findings come from source review.
- I did not inspect the Apps Script deployment settings or whether the deployed Firestore rules exactly match the file; the successful anonymous read is consistent with them.
