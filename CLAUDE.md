# CLAUDE.md — Alyn's Poultry Supply Mobile POS

Context for Claude Code (or any future coding agent) working in this repository.

Last updated: **25 December 2026**. The Firestore → Supabase migration is complete, the hosted
backend is live, and the owner has confirmed the app works and changed the temporary password.
Treat the hosted project and its data as **production business data**. A separate responsive
owner web portal exists in the sibling repo `../AlynPOS-Web`; its additive analytics migration is
in this repo and applied to hosted, and the portal is deployed at
<https://alynpos-owner-portal.vercel.app> (see below).

Read these alongside this file:

- **`SUPABASE_SETUP.md`** — authoritative runbook for the hosted deployment, roles/RLS, data import,
  verification, local Supabase, and known limitations.
- **`README.md`** — product overview, features, setup, and public APK link.
- **`supabase/migrations/`** — executable source of truth for the database schema, RPCs, and RLS.
- **`PROJECT_REVIEW.md`** — pre-migration security/reporting review. Its header explains which
  findings the migration fixed and which remain. Do not treat Firebase-specific details as current.

If this file and the current code/SQL disagree, the code/SQL wins — update this file.

## 1. What this is

An Android point-of-sale app for a poultry-supply shop in the Philippines. It is a single-module
Kotlin/Jetpack Compose app (package `com.example`; application ID
`com.aistudio.alynspoultrypos.pnzrqs`) used by an owner and cashiers on phones/tablets. Server logic
lives in Supabase Postgres functions. A separate responsive owner web portal (React/TypeScript/Vite)
lives in the sibling repo `../AlynPOS-Web`; it is not part of this Gradle repo and uses the same
Supabase project. See its `README.md` and the notes below.

Main capabilities: POS with variants and custom prices, inventory/category management, paid and
unpaid (utang) sales, employee cash-outs, family borrows, store operational expenses, a dashboard
with sales charts, FIFO capital-recovery reporting, offline reads/writes, and a secondary Google
Sheets export.

Core stack:

- Kotlin 2.2.10, Jetpack Compose + Material 3, single `MainActivity`, MVVM + repository pattern.
- supabase-kt 3.2.6 (Postgrest, Auth, Realtime), Ktor OkHttp, kotlinx.serialization.
- Room 2.8.4 (offline queue + read cache), DataStore Preferences (cached auth profile).
- Gradle KTS + version catalog. Min SDK 24, target/compile SDK 36, Java 11.
- Server: Supabase Postgres, RLS, `SECURITY DEFINER` RPCs, Auth email/password, Realtime.

### Hosted deployment

- Supabase project **AlynPOS**, ref `lbnzwsyueondedxwcnvi`, URL
  `https://lbnzwsyueondedxwcnvi.supabase.co`.
- The repo-root **`.env` is gitignored and populated** with the hosted URL and publishable key.
  It supplies `BuildConfig.SUPABASE_URL` / `SUPABASE_ANON_KEY` through the Secrets Gradle plugin.
  `SUPABASE_ANON_KEY` is the old variable name but holds the **publishable** key.
- Public sign-up is **disabled** (keep it off), email confirmation is required, minimum password
  length is 8. The only Auth user created for handoff is the owner; `public.profiles.role = 'admin'`,
  display name `Alyn`. No cashier accounts have been created yet. The owner's password is known only
  to the owner — never try to recover or store it.
- The three original migrations (`20261225000100`–`20261225000300`) are applied and recorded on the
  hosted project's migration history. A fourth additive migration,
  `20261225000400_owner_web_analytics.sql`, adds the owner portal's admin-only analytics RPCs. It
  was applied to hosted via Supabase SQL Editor on 25 Dec 2026 (owner-approved) and its functions
  are verified installed. SQL Editor does not add a `schema_migrations` entry, so CLI migration
  history metadata may still show only the original three; re-running the file via `db push` is
  safe/idempotent. It only creates read-only functions/grants; no table or business-data changes.
- Imported Firestore baseline: **8,877 rows** — 13 categories, 68 products, 92 variations, 4,057
  transactions, 4,638 transaction items, 0 cash-outs, 6 borrows, 3 operational expenses. Legacy
  IDs were preserved and identity sequences advanced. These counts are a migration baseline, not
  an expected live count after the shop uses the app.
- `.env` exists only locally and is ignored. BuildConfig exposes the publishable key, which is
  fine; it is designed to ship in the client and protected by RLS.

### Still open / user-side items

- Create cashier accounts in Supabase Auth, then set names (and roles) using
  `supabase/snippets/manage_staff.sql`; each user must sign out and in after a profile change.
- The owner web portal is deployed at <https://alynpos-owner-portal.vercel.app> (Vercel production)
  and its migration is installed on hosted. Remaining manual check: the owner signs in there with
  the existing owner account; hosted sign-in-page/route checks and anon-denial checks were
  automated, but no real owner password was used in tests.
- Old Firestore and its rules may still be live and publicly readable. The old Google Apps Script
  endpoint is hardcoded in `MainActivity.kt` and is intended to be deployed without a shared
  secret. Lock both down only as an explicit cutover task — removing the Sheets URL changes app
  behavior. See `SUPABASE_SETUP.md` §6–7.
- A Supabase personal access token was shared during the migration and the owner was told to
  revoke it. Revocation was not confirmed. Do not search for or echo that token.
- No scheduled Supabase backups; no in-app user-management/forgot-password flow.
- The public APK is **debug-signed**, not a Play Store release. Release signing needs
  `my-upload-key.jks` and env vars `STORE_PASSWORD` / `KEY_PASSWORD` (see `app/build.gradle.kts`).
- The migration changes are **uncommitted** in the working tree. Do not reset, discard, or
  force-checkout the working tree. Do not commit unless asked.

## 2. Guardrails

- **Never put a `service_role`/secret key** in the Android app, `.env`, `.env.example`, tracked
  docs, Gradle files, or logs. The app only ever receives the publishable key. `service_role` is
  only for a shell-local import/environment variable.
- **Never commit or print `migration/firestore-export.json`** — it contains real customer names
  and debts and is gitignored. `app/google-services.json`, `.env`, and APKs are also ignored.
- **Do not mutate the hosted database for experiments** or run import/clear/reset functions there.
  It contains live shop data. Use an isolated local Supabase stack or disposable test rows with
  cleanup, and get explicit consent before any hosted schema/data operation.
- Applied migrations are the hosted history. Do not silently rewrite them; add a new timestamped
  migration for future schema changes. Remote CLI operations need a logged-in CLI; a local stack
  additionally needs Docker.
- Do not enable public sign-up or add a client policy that lets users pick/change their own role.
  Role and ownership checks belong in Postgres, not just the Compose UI.
- Preserve the atomic/idempotent write paths. Do not replace `record_sale` with separate client
  `insert` calls, do not change `client_uuid` semantics, and do not let "Delete All Data" restart
  identity sequences (Google Sheets de-duplicates by transaction ID).
- Read the relevant code before editing. The UI files are large (1,000–2,000+ lines each); make
  targeted changes rather than broad rewrites. Keep the existing code style.

## 3. Commands

Run from the repository root in PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest       # JVM/Robolectric unit tests
.\gradlew.bat lintDebug               # Android lint
.\gradlew.bat assembleDebug           # debug APK
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug   # full local check
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

Last known full run (25 Dec 2026): **BUILD SUCCESSFUL** — 27 tests, 0 failures, 1 skipped; lint
0 errors, 66 warnings, 4 hints. The skipped test is `LocalSupabaseSdkSmokeTest`, which only runs
when `SUPABASE_LOCAL_URL`, `SUPABASE_LOCAL_ANON_KEY`, `SUPABASE_LOCAL_EMAIL`, and
`SUPABASE_LOCAL_PASSWORD` are set (they point at a test project, not the production owner
account). Tests are mostly pure calculations, serialization, cache DAO, and Robolectric; there is
no committed CI suite covering repository sync or RLS.

Migration verification was done with **gitignored** scripts/logs in `build/` (e.g.
`build/verify-hosted.mjs`, `build/verify-supabase.mjs`) — 80 hosted assertions, 47 local
assertions, and a real supabase-kt sign-in/read/RPC/Realtime smoke test. These are evidence from
the migration, not app tests; don't assume they exist on another machine.

Local Supabase (optional, needs Docker Desktop; ports are 553xx because 543xx is blocked here):

```powershell
npx supabase@3.8.0 start
npx supabase@3.8.0 db reset     # LOCAL stack only — never against the hosted project
npx supabase@3.8.0 stop
```

Local Studio: `http://127.0.0.1:55323`; API: `http://127.0.0.1:55321`. `supabase/seed.sql` does not
create accounts. See `SUPABASE_SETUP.md` §9. Do not point the production `.env` at localhost.

The importer is already done; never rerun blindly now that live sales exist. Its shell contract is
`SUPABASE_URL` + `SUPABASE_SERVICE_ROLE_KEY`, with `node migration\import-supabase.mjs --dry-run`
as the non-network validation mode.

## 4. Code map and app flow

| Path | Responsibility |
|---|---|
| `app/src/main/java/com/example/MainActivity.kt` | Single activity. Manual screen switching with `currentScreen` strings (`HOME`, `POS`, `TRANSACTIONS`, `CASH_LOG`, `INVENTORY`), bottom nav, scaffold/snackbar, auth/loading gates. No `NavHost`. Hardcodes the Sheets URL. |
| `data/SupabaseClientProvider.kt` | `SupabaseConfig` + singleton supabase-kt client (`Auth`, `Postgrest`, `Realtime`). |
| `data/SupabaseAuthManager.kt` | Email/password sign-in/out, password update, role/name profile, session restore, DataStore profile cache. |
| `data/SupabasePOSRepository.kt` | Main data layer: cached/Realtime flows, all writes/RPCs, offline queue flush, Sheets payloads, pagination helper. |
| `data/Entities.kt` | Domain models and `Role`; `@SerialName` maps to snake_case Postgres columns. Responses include audit columns the models omit. |
| `data/SheetSyncManager.kt` | Google Apps Script POST and pending-Sheet queue. |
| `data/NetworkMonitor.kt` | Connectivity `StateFlow` and reconnect flow. |
| `data/DateUtils.kt` | `Asia/Manila` shop-day boundaries/horizons. |
| `data/local/*` | Room database v5: pending transactions/items, cash-outs, borrows, operational expenses, Sheet entries, cached collections. |
| `viewmodel/POSViewModel.kt` | One ViewModel for auth, cart, filters, screen state, write actions, all dashboard/operations/FIFO report calculations. |
| `ui/screens/*.kt` | `POSScreen`, `InventoryScreen` (admin only), `TransactionsScreen`, `DashboardScreen` (includes settings), `CashLogScreen` (expenses/borrows/operational/FIFO), `LoginScreen`. |
| `supabase/migrations/*.sql` | Schema → functions → RLS/publications, applied in filename order. |
| `supabase/migrations/20261225000400_owner_web_analytics.sql` | Owner web portal only: admin-only read RPCs `owner_activity_bounds()` / `owner_dashboard(...)`; applied to hosted via SQL Editor on 25 Dec 2026. |
| `supabase/snippets/*.sql` | Manual staff/role SQL; `manage_staff.sql` is the safe copy-paste source. |
| `migration/*.mjs` | Old Firestore read-only export and idempotent service-role import. |
| `sheets-sync.gs` | Apps Script bound to the legacy Google Sheet; the app POSTs rows/status updates to it. |

Useful conventions:

- `MainActivity` creates the repository and `POSViewModelFactory`; dependencies are manual (no DI
  framework). Screens observe `StateFlow`s and call ViewModel methods. User-visible messages go
  through `POSViewModel.userMessages` → snackbar.
- The UI is intentionally **light-only** and pins the system bars light. Day grouping uses
  `Asia/Manila`, independent of device time zone.
- The bottom nav hides Inventory for cashiers. `MainActivity` also refuses to render it. These are
  UX/defense-in-depth only: Postgres RLS/RPC role checks are the security boundary.
- Money is represented as Kotlin `Double` at the UI boundary and rounded with
  `Double.roundToCentavos()`; Postgres stores `numeric(14,2)`. Product `multiplier` converts a
  variant quantity to base stock (1 = kilo, 50 = 50 kg bag). Fractional quantities are valid.
  `supply_count = null` means stock is untracked. Tax and discount exist in the schema/RPC but the
  current checkout UI sends both as 0.
- `PosViewModel` has no per-screen ViewModel split. Filters/cart/report calculations are all in
  that file; report math near the bottom is pure and covered by `OperationalReportSummaryTest`.

### Owner web portal (separate repo)

- Location: sibling `../AlynPOS-Web` (React 19 + TypeScript + Vite + Tailwind + TanStack Query +
  Recharts). Its README has setup, hosting, analytics definitions, and verification details.
  Live at <https://alynpos-owner-portal.vercel.app> (Vercel project `alynpos-owner-portal`;
  production/preview/development env vars stored there).
- Screens: owner-only login, Overview dashboard with date presets, and Inventory management.
  It reads catalogue tables through existing RLS SELECTs (paginated across all rows) and uses the
  existing admin RPCs for product/category writes and product deletion. It never calls
  `clear_all_business_data`, `record_sale`, or any transaction mutation.
- Analytics comes from the new migration 4 RPCs (not from downloading the mobile app's capped
  3,000-transaction window): `owner_dashboard(p_start_ms, p_end_ms)` and
  `owner_activity_bounds()`. They check `is_admin()`; a cashier signed into the web app sees an
  access-denied screen and gets `not_authorized` from the RPCs even if they bypass the UI.
- Owner login uses the existing Supabase Auth account and browser session; only the publishable
  key is in the frontend. The portal's ignored `.env.local` points at hosted; `.env.test.local` /
  `.env.e2e.local` hold local-only test values and must never be committed.
- Local verification (25 Dec 2026): 16 unit tests, 161 analytics-RPC assertions, 8 Playwright tests
  (4 flows × desktop + Pixel 7, including live Realtime sync), lint/typecheck/build green.
  Hosted checks: production `/`, `/login`, `/inventory` return 200; production sign-in page renders
  in headless Chromium; anon REST calls to both new RPCs return 42501 permission denied (present
  and blocked to anon). Hosted owner sign-in was not automated. No hosted shop data was changed.

## 5. Database contract

All timestamps in business tables are **epoch milliseconds in `bigint`** except `created_at`
columns, which are `timestamptz`. Tables (all in `public`, all RLS enabled):

- `profiles` — `id uuid` = `auth.users.id`, `role` ∈ `admin|cashier`, `display_name`, `created_at`.
  New Auth users get a cashier profile via the `on_auth_user_created` trigger; display name comes
  from metadata or the email prefix. Client cannot insert/delete profiles. An admin-update RLS
  policy exists, but no table `UPDATE` grant is issued to `authenticated`; change roles/names from
  the Supabase SQL editor (or a service-role/admin API path), not from the app. After a change,
  sign out and in so the cached app profile updates.
- `categories` — id, name (case-insensitive unique), created_at.
- `products` — id, name, `category` text (denormalized, not a foreign key), nullable
  `supply_count` double, nullable `image_uri`, audit timestamps.
- `product_variations` — id, `product_id` FK cascade, name, price ≥ 0, multiplier > 0.
- `transactions` — id; unique `client_uuid`; customer_name; timestamp; status
  `PAID|UNPAID|VOIDED`; subtotal/tax/discount/total_amount; null `settled_timestamp`;
  `created_by` default `auth.uid()`; created_at.
- `transaction_items` — id, transaction_id FK cascade, product_id (intentionally not FK),
  snapshot product_name/variation_name, price = charged unit price, quantity > 0, multiplier.
- `cash_outs` — id, unique client_uuid, cashier_name, amount, note, timestamp, created_by.
  Cashier ownership in RLS is by **`cashier_name = current profile display_name`**, not
  `created_by`. Keep display names unique and stable; renaming orphans that cashier's edit/delete
  access to old entries (admins can still manage them).
- `borrows` — id, unique client_uuid, borrower_name, amount, note, timestamp, null
  `returned_timestamp`, created_by.
- `operational_expenses` — id, unique client_uuid, title, amount, note, timestamp, created_by.

RPCs are the public write API. Every function sets `search_path = public, pg_temp` and
`SECURITY DEFINER`, and re-checks the caller's profile. Signatures live in
`supabase/migrations/20261225000200_functions.sql`; Android DTOs in `SupabasePOSRepository.kt`
must match the SQL parameter names exactly.

- **`record_sale(p_client_uuid, p_customer_name, p_timestamp, p_status, p_subtotal, p_tax,
  p_discount, p_total_amount, p_items, p_enforce_stock)` → `sale_id`** — any staff. Requires
  non-empty valid items, status `PAID`/`UNPAID`, a customer name for UNPAID, and totals agreeing
  with the item sums (`subtotal = Σ price×quantity`, `total = subtotal + tax − discount`, within
  one centavo). Idempotent on `client_uuid`: an existing UUID returns its original id and changes
  nothing. Otherwise inserts the sale + items and subtracts `Σ quantity×multiplier` from every
  tracked product. `p_enforce_stock = true` (online) rejects insufficient tracked stock;
  `false` (offline replay) records the sale and may make stock negative on purpose.
- **`mark_transaction_paid(transaction_id)`** — staff. UNPAID → PAID and sets the server-time
  `settled_timestamp`; retrying a PAID id is a no-op; a VOIDED id raises.
- **`void_transaction(transaction_id)`** — admin only. Locks the transaction, sets VOIDED, restores
  stock exactly once; voiding again is a no-op.
- **`delete_transaction(transaction_id)`** — admin only. Restores stock if the sale was not
  already VOIDED, then deletes the sale; items cascade. Missing ids return quietly.
- **`clear_all_business_data()`** — admin only. Truncates the 8 business tables and returns the
  deleted count; leaves profiles and **does not reset identity sequences**. The client separately
  clears its Room pending queue and read cache. It does not clear/fix the Google Sheet.
- **`create_category(p_name)` → created boolean** — admin; case-insensitive duplicate returns false.
- **`delete_category(p_category_id)` → deleted boolean** — admin; refuses while any product has
  that category name.
- **`create_product(p_name, p_category, p_supply_count, p_image_uri, p_variations)` → id** — admin.
  Atomically inserts the product, its variations, and the category if new.
- **`update_product(p_id, p_name, p_category, p_image_uri, p_original_supply_count,
  p_new_supply_count, p_variations)`** — admin. Replaces product fields and **deletes/reinserts all
  variations** (their ids change). Stock edits are a delta: if both old and current stock are
  numeric it applies `new − original` to the live DB value, so a sale since the form opened is
  not clobbered. If tracking is being enabled/disabled, the entered value becomes the absolute
  stock.
- **`reset_identity_sequences()`** — `service_role` only; importer helper. Advances every
  sequence to max(id)+1. Not callable with the app key; never restart ids for a "fix".
- **`count_all_records()`** — staff; sum across all business tables (used by Settings).
- `create_category` / `delete_category` / product RPCs are admin even though staff can read the
  catalogue. Category/product variation writes go through those RPCs; the only direct product
  write granted to authenticated users is DELETE (variations cascade). Cash-outs, borrows, and
  operational expenses have direct table grants/RLS as described below. Transactions/items are
  read-only to clients and change only through RPCs.

### Owner portal read RPCs (migration 4; hosted-applied)

- **`owner_activity_bounds()`** — admin only. Returns JSON `{ earliest_ms, latest_ms }` from the
  transaction / cash-out / borrow / operational-expense timestamps. Used by the web portal's All
  time preset; no raw rows are returned.
- **`owner_dashboard(p_start_ms bigint, p_end_ms bigint)`** — admin only. Returns one JSON snapshot
  with `range` (echoed inclusive ms bounds, `granularity` day/week/month, timezone Asia/Manila),
  `overview`, `series`, `top_products` (up to 10), and `categories`. It aggregates the whole
  dataset server-side. Sales/overview exclude VOIDED and use the sale timestamp; paid/unpaid are
  the current status subsets. Operating balance = recorded sales − store expenses − employee
  cash-outs (counts utang as sales; excludes family borrows and COGS; not full accounting profit).
  Outstanding utang and borrows are current all-time balances. Buckets are zero-filled; daily for
  ≤31 days, weekly ≤180 days, monthly beyond. Product/category revenue is line-item price ×
  quantity using current product labels, falling back to the item snapshot / Uncategorized.
- Both are `SECURITY DEFINER`, `search_path = public, pg_temp`, read-only, check `is_admin()`,
  revoke EXECUTE from PUBLIC/anon and grant EXECUTE to `authenticated` only. They are installed on
  hosted (verified via anon 42501 permission-denied checks); migration-history metadata caveat
  above applies.

### RLS and privileges

- `anon`: no table privileges anywhere; the publishable key alone cannot read shop data.
- `authenticated`: SELECT on all tables via `is_staff()` (a profile row for `auth.uid()`).
  `is_admin()` is the role check for privileged operations.
- `profiles`: SELECT all staff; an admin-update RLS policy exists but no client UPDATE grant and
  no client INSERT/DELETE policy. Role/name changes are done from SQL as above.
- `categories`, `products`, `product_variations`: staff SELECT; RLS has admin-write policies,
  but table grants give `authenticated` only SELECT plus DELETE on products. Saves go through the
  RPCs; a direct product DELETE cascades its variations.
- `transactions`, `transaction_items`: staff SELECT only. RPCs perform writes as definer owner.
- `cash_outs`: staff SELECT; INSERT/UPDATE/DELETE allowed only for admins or when
  `cashier_name = current_display_name()`. Using someone else's name is rejected by RLS.
- `borrows`, `operational_expenses`: staff SELECT; admin write only.
- `service_role` bypasses RLS but hosted projects needed **explicit grants**: migration 3 grants
  `all` on all 9 tables and sequences to `service_role` (a hosted-only gap found and fixed during
  migration). Any new table/sequence/function must be granted deliberately.
- All business tables are in the `supabase_realtime` publication with `replica identity full`.
  RLS still filters events. Profiles are not subscribed. New Realtime tables need publication
  membership and a subscription in the repository.
- Function execution is revoked from `public`/`anon`, granted to `authenticated` where intended.
  `reset_identity_sequences` is service_role only. Do not expose a new definer function without
  explicit grants and its own role check.

### Staff setup

Create users in Supabase **Authentication → Users → Add user** with Auto Confirm on; never enable
public signup. New accounts are cashiers automatically and their display name defaults to the
email prefix. Use `supabase/snippets/manage_staff.sql` to list staff, set a name, or change a
role. Role lives in `public.profiles.role`, not in auth metadata. There is no in-app staff screen.

## 6. Offline, cache, and sync behavior

This is the most delicate part of the app. Preserve these semantics when editing.

**Reads.** Each table flow in `SupabasePOSRepository.cachedTableFlow` emits the last Room
`cached_collections` snapshot immediately, then refreshes from Supabase on (a) its own Realtime
`postgres_changes` subscription, (b) the repository refresh signal after local writes/reconnect,
(c) a 60-second poll fallback, and (d) initial collection. Fresh lists are re-cached. On a failed
refresh with a usable cache, the old data stays and the error is logged; with no cache it is
surfaced. Each flow owns a uniquely named Realtime channel and unsubscribes in `finally`.
The first-ever hosted Realtime tenant connection can be slow and was seen missing its first
event; the retry after warm-up passed. Polling is the fallback, so don't rely on instant cross-
device update as the only refresh mechanism. Background passes also run on sign-in, reconnect, and
every 120 seconds while the process is alive.

**Read Windows.** PostgREST caps a response at 1,000 rows; `fetchPages` loops. Product-ish tables
load fully, but UI data is bounded: newest **3,000** transactions, **10,000** items, and 3,000
each of cash-outs/borrows/operational expenses. "All Time" dashboard/report math operates on
those lists, so at that volume it is not truly all time. Page through all rows only in explicit
full exports (as `resyncAllToSheets` does). Use `fetchPages` for any new query, not one
`.select()`.

**Offline writes.** Only *adding* a sale, cash-out, borrow, or operational expense has a Room
queue. Edits to a product/category, marking paid, voiding, marking a borrow returned, etc. require
the record to be synced and online. New local rows are merged into UI flows with **negative IDs**
(`-localId`); the UI must treat them as pending. `requireSynced(id)` rejects edits of negative ids
with `PendingSyncException`. Exceptions: deleting a pending sale/log removes the Room row.

- `processTransaction` first tries `record_sale` online with `p_enforce_stock=true`. Only
  connectivity-class errors (`IOException`, or exception class name containing Timeout/Connect)
  fall back to the Room queue; real server rejections (oversell, bad customer/totals) propagate so
  the UI reports "nothing was recorded". If truly offline it queues directly. Queueing returns a
  negative id.
- A queued sale's UUID is deterministic from `(scope, per-install id, Room localId, createdAt)`
  using `UUID.nameUUIDFromBytes`; `syncPendingTransactions` retries with the same UUID and
  `p_enforce_stock=false`. Thus retries after a crash/ambiguous response are intended to return
  the original sale instead of deducting stock twice. Logs queue via deterministic UUID upserts
  with `ignoreDuplicates=true` on the unique `client_uuid`.
- The queue flush is single-flight (`syncMutex.tryLock`), requires `AuthState.SignedIn`, and runs
  oldest sale first (`created_at`), then cash-outs, borrows, operational expenses. A successful
  sale calls `record_sale`, queues its Sheets row, refreshes flows, then deletes the pending row.
  Each type **stops at its first failure**; a permanently rejected queued row can stall later rows
  of that type. The 60s/120s timers plus reconnect/sign-in retry it. Manual Settings "Sync" uses
  the same path.
- Offline replay intentionally does **not** reject insufficient stock: the sale happened at the
  counter; the product supply eventually goes negative so it is visible. There is no pending-sale
  stock reservation in the product grid yet; online checkout is the only stock-enforced path.
- `clearAllData` holds the sync mutex, calls the admin RPC, clears all pending/cached Room rows,
  then refreshes. Identity sequences are untouched.
- Room is version 5 and has an explicit 4→5 migration for the cache table, but still uses
  `fallbackToDestructiveMigration()`. An unmigrated future version bump can silently wipe unsynced
  sales — add a `Migration` whenever the schema changes; do not trust the old "safe" comment.

**Cautions to verify before changing sync.** These are code-level observations, not failures seen
in the normal tested flows:

- The UUID for an online `record_sale` attempt is random and is **not carried into** the Room
  fallback. If a server commits but the response times out after the server commit, the sale is
  queued and later replayed under a different deterministic UUID (possible duplicate). The same
  applies to online inserts of single-row logs. Existing idempotency proves *retrying the same
  UUID* is safe, not ambiguous-success recovery.
- `record_sale`'s stock sufficiency check is a read before the later stock UPDATE, without an
  explicit row lock. Sequential oversell rejection is tested; do not assume a robust guarantee for
  two truly simultaneous online checkouts at exactly the remaining quantity. Add a lock or a
  concurrency proof/test before touching this path.

**Google Sheets is secondary.** Supabase is the source of truth. `MainActivity` sets the hardcoded
Apps Script URL on the repository's `SheetSyncManager`; if blank, Sheets is disabled. Successful
sales enqueue a payload (daily order number computed from the full day's rows) and status updates
are enqueued for mark-paid/void. Offline/failed posts go to `pending_sheet_entries`; queued entries
are flushed sequentially after Supabase sync. Sheet rows are de-duplicated by Tx ID in the script,
which is why imported ids were preserved and sequences never restart. Known pre-existing gaps:
HTTP 2xx is treated as success without checking the script's JSON `success` flag; status-update
success doesn't ensure the row exists; deleting a transaction does not remove its Sheet row;
`resyncAllToSheets` re-enqueues every transaction and relies on the script to skip existing ids.
There is no shared secret on the endpoint. Do not "improve" Sheets by losing or rewriting ids.

## 7. Reporting quirks and known limitations

These predate the Supabase migration and were deliberately left unchanged. Only change them when
that is the requested task:

- **Profit definitions disagree.** Dashboard "Net Income" subtracts only employee cash-outs and
  includes unpaid sales; the Store Operational report subtracts both store and employee expenses
  but still counts unpaid sales; the FIFO capital-recovery view uses only PAID transactions dated
  by `settledTimestamp`. Don't present one as canonical without reading the code/tests.
- Dashboard/report math uses the 3,000-transaction read window (and bounded expense lists) above;
  "All Time" is not all time past that volume.
- History order numbers are derived from the **filtered** transaction list, so filters can renumber
  on-screen rows relative to the daily order number sent to Sheets. Receipt line totals may use
  `variation.price` instead of the custom `unitPrice`, and the receipt date is generated at print
  time. Validate/repair these if asked to touch receipts/order numbering.
- No in-app staff management, signup, or forgot-password email. Password change in Dashboard
  settings updates the signed-in user; the minimum is 8 characters. Auth dashboard can reset.
- No audit trail beyond `created_by` on rows. All staff can read all shop data by design.
- Legacy/unused dependencies and template leftovers remain (Moshi/Retrofit, Roborazzi setup,
  commented Gradle dependencies, `.env.example` Gemini placeholder). The app writes no Gemini key.
- Fresh installs have no offline cache until data has loaded once.
- The owner web portal's analytics (migration 4) use their own explicit Operating snapshot
  definition documented above; they do not use these older mobile "Net income" numbers.

## 8. Likely next tasks (not yet approved or built)

- Optional admin-only Staff management page: needs a secure server-side path for creating users or
  changing role/name — not just a new UI screen (Auth Admin API needs a server-side secret/Edge
  Function; role updates currently use SQL snippets).
- Release-signed APK + keystore/password setup; backups; lock down old Firestore/Apps Script.
- Reporting consistency, read pagination/aggregation beyond 3,000 rows, receipt/order-number fixes.
- Recurring sync/robustness refinements: preserve the attempted UUID on queue fallback, stock race
  protection, WorkManager scheduling, Sheets success/error handling.
- Owner web portal follow-ups (optional, not yet approved): CSV/Excel exports, shared server-side
  low-stock threshold, route-level code splitting. The portal is live at
  <https://alynpos-owner-portal.vercel.app>; the owner's first hosted sign-in is the final manual
  check.

When the user asks for one of these, first confirm scope against `SUPABASE_SETUP.md` and the
existing working tree — do not treat this list as permission to start them.
