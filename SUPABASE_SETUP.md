# Supabase setup & migration runbook

The app's cloud backend is now **Supabase (PostgreSQL + Auth + Realtime)** instead of Firebase
Firestore. This file is both the runbook for a fresh Supabase project and the record of the current
hosted deployment. You only do the cloud steps once; after that the shop staff just use the app
with the accounts you create.

> **Current deployment — 25 Dec 2026.** The hosted project **AlynPOS**
> (`https://lbnzwsyueondedxwcnvi.supabase.co`) is provisioned: the three original POS migrations
> and the additive owner-portal analytics migration are applied,
> the existing Firestore data is imported (8,877 records), public sign-up is disabled (minimum
> password length 8), and the owner account exists with role `admin` and display name **Alyn**.
> The repo's gitignored `.env` holds this project's URL + publishable key, and the debug APK at
> `app/build/outputs/apk/debug/app-debug.apk` was built with it. The owner has changed the
> temporary password; it is known only to the owner.
>
> **Still to do:** create any cashier accounts you need (step 3), install and sign in on the shop
> devices, then cut over and lock down the old Firestore + Apps Script endpoint (step 6). The
> `migration/firestore-export.json` export is local/gitignored and contains customer data.
>
> **Web download (public):** <https://lbnzwsyueondedxwcnvi.supabase.co/storage/v1/object/public/downloads/AlynPOS.apk>
> — served from the public `downloads` Storage bucket (25 MB, debug build).
>
> **Owner web portal:** a responsive owner portal lives in the separate sibling repository
> `../AlynPOS-Web` and is live at <https://alynpos-owner-portal.vercel.app> (Vercel production).
> Its additive analytics migration (`supabase/migrations/20261225000400_owner_web_analytics.sql`)
> was applied to hosted via SQL Editor on 25 Dec 2026; sign-in with the existing owner account —
> see [§12](#12-owner-web-portal-separate-repo).

> **Security in one paragraph.** The Android app only contains the **publishable (anon) key**,
> which is allowed to do nothing until a staff account signs in. Row Level Security (RLS) then
> decides what that account can read/write, using its row in `public.profiles` (`admin` or
> `cashier`). Keep public sign-up **off**, create accounts only from the Supabase dashboard, and
> never put the `service_role`/secret key in the app or `.env`.

---

## What is included

| Path | Purpose |
|---|---|
| `supabase/migrations/20261225000100_schema.sql` | Tables, constraints, indexes, new-user profile trigger |
| `supabase/migrations/20261225000200_functions.sql` | Atomic RPCs: `record_sale`, `void_transaction`, `delete_transaction`, `mark_transaction_paid`, product/category saves, clear-all, counts, import sequence reset |
| `supabase/migrations/20261225000300_rls.sql` | Row Level Security policies, table grants, Realtime publication |
| `supabase/migrations/20261225000400_owner_web_analytics.sql` | Owner web portal only: admin-only read RPCs `owner_activity_bounds()` / `owner_dashboard(...)`. Additive; applied to hosted via SQL Editor 25 Dec 2026. |
| `supabase/config.jsonc` | Local Supabase config (sign-ups disabled, local ports 553xx) |
| `supabase/snippets/promote_admin.sql` | One-time owner promotion after creating the Auth user |
| `migration/export-firestore.mjs` | Read-only Firestore → JSON export (Node 20+) |
| `migration/import-supabase.mjs` | JSON → Supabase import (service role, idempotent) |
| `.env.example` | App config template (`SUPABASE_URL`, `SUPABASE_ANON_KEY`) |

---

## 1. Create the Supabase project

> **Done for the hosted project.** This section is kept for reference or a fresh setup.

1. Go to <https://supabase.com/dashboard> → **New project**. Pick a region near the Philippines
   (Singapore/Tokyo) and save the database password somewhere safe.
2. **Project Settings → API** gives you:
   - **Project URL** — looks like `https://abcdefghijklm.supabase.co`
   - **Publishable key** (new projects) or **anon** key (older projects)
3. Never copy the **secret** / `service_role` key into the Android app or into `.env`.

## 2. Apply the database schema

For the mobile app you need the three original migration files applied, in filename order. A fresh
project using the owner web portal should also apply the fourth additive analytics file. Choose
**one** of the options.

> **Done for the hosted project.** The three original migrations were applied on 25 Dec 2026 and
> recorded in `supabase_migrations.schema_migrations`. The fourth file
> (`20261225000400_owner_web_analytics.sql`) was applied to hosted through the SQL Editor on
> 25 Dec 2026, with owner approval, and both new RPCs are verified installed. Because SQL Editor
> does not write a `schema_migrations` row, CLI migration history metadata may still list only the
> original three; a later `db push` may re-run the idempotent file. Hosted data/tables were not
> changed. Re-run from scratch only on a fresh project.

### Option A — Supabase CLI (recommended)

Requires Node 20+ and Docker only if you also want a local stack. To push to your hosted project:

```powershell
npx supabase@3.8.0 login
npx supabase@3.8.0 link --project-ref <your-project-ref>
npx supabase@3.8.0 db push
```

`db push` applies the files in `supabase/migrations/` in order.

### Option B — SQL editor (no CLI)

In the dashboard open **SQL Editor → New query** and run the files from the repo, in order:

1. `supabase/migrations/20261225000100_schema.sql`
2. `supabase/migrations/20261225000200_functions.sql`
3. `supabase/migrations/20261225000300_rls.sql`
4. `supabase/migrations/20261225000400_owner_web_analytics.sql` (owner web portal only)

Each file expects the previous one to have run. If you get an error, fix it and re-run only on a
fresh project (the migrations are not written to be partially re-run).

> The app has no built-in database backup. Set up a Supabase backup/export schedule after go-live.

## 3. Set up Auth accounts and roles (required)

> **Done for the hosted project:** sign-up is already off (minimum password 8), and the owner
> account is created and promoted to `admin`. Skip items 1–4 for that account; item 5 is how to
> add any cashiers you need. The owner has already changed the temporary password.

1. **Authentication → Sign In / Providers** (or **Authentication → Providers → Email**):
   turn **OFF “Allow new users to sign up”**. Public sign-up must stay off: anyone who could create
   an account would get a staff profile and read shop data.
2. **Authentication → Users → Add user → Create new user**:
   - email: the owner's email
   - password: 8+ characters (also set **Authentication → Password strength → Minimum length = 8** in the
     hosted dashboard; the local `supabase/config.jsonc` already does this for local dev)
   - **Auto Confirm User: ON**
3. The trigger `on_auth_user_created` gives every new account a `public.profiles` row with
   `role = 'cashier'` and a display name taken from the email's local part.
4. Promote the owner to `admin` and set a clean name. In **SQL Editor**, edit the email in
   `supabase/snippets/promote_admin.sql` and run it:

   ```sql
   update public.profiles p
   set role = 'admin', display_name = 'Alyn'
   from auth.users u
   where u.id = p.id and u.email = 'owner@example.com';
   ```

5. Create one Auth user for each cashier the same way. They are cashiers by default. Give them a
   distinct display name (this is what identifies them on cash-out records):

   ```sql
   update public.profiles p
   set display_name = 'Maria'
   from auth.users u
   where u.id = p.id and u.email = 'maria@example.com';
   ```

   Copy-paste single queries for listing staff, setting a display name, and switching roles are in
   `supabase/snippets/manage_staff.sql`.

6. Check everything:

   ```sql
   select u.email, p.role, p.display_name
   from auth.users u join public.profiles p on p.id = u.id
   order by u.email;
   ```

### What each role can do (enforced by RLS, not just the UI)

| Action | Cashier | Admin |
|---|---|---|
| Read products, variations, categories, transactions, items, cash-outs, borrows, expenses | yes | yes |
| Record a sale / mark an unpaid sale paid | yes | yes |
| Add/edit/delete **own** cash-out (matched by display name) | yes | all |
| Create a sale that fails the stock check (online checkout) | no — RPC rejects | no — RPC rejects |
| Manage inventory (products, variations, categories) | no | yes |
| Void / delete a sale, restore stock | no | yes |
| Add/edit borrows & store operational expenses | no | yes |
| Clear all business data, change roles | no | yes |

You can add another admin later with the same `update public.profiles` snippet.

**Password changes:** a signed-in user can change their own password from Dashboard → Settings →
Change Password. To reset a forgotten password, use the Supabase dashboard (Authentication → Users).
There is no in-app “forgot password” flow.

## 4. Configure and build the Android app

For this working tree `.env` is **already populated** with the hosted project URL + publishable
key (it is gitignored) and the current debug APK was built with it. To rebuild after a code change:

```powershell
.\gradlew.bat assembleDebug
# APK: app\build\outputs\apk\debug\app-debug.apk
```

For a fresh checkout or a different project, copy `.env.example` → `.env` and set these two values
from **Project Settings → API**:

```dotenv
SUPABASE_URL=https://<your-project-ref>.supabase.co
SUPABASE_ANON_KEY=<publishable key, or legacy anon key>
```

`.env` is gitignored. If you skip this step and leave the placeholders, the app shows a
“Supabase isn't configured” screen instead of crashing.

The app no longer needs `app/google-services.json`; the migration export script uses it only to
find the old project id + API key. You can delete it after the migration.

## 5. Move your existing Firestore data

> **Done for the hosted project.** The read-only export was run on 25 Dec 2026 and the import
> completed: 13 categories, 68 products, 92 variations, 4,057 transactions, 4,638 items, 6 borrows
> and 3 operational expenses (8,877 rows; the old cash-outs collection was empty). Counts, sums,
> ID ranges and next sequence values matched the export. The instructions below remain for a
> re-import or future reference — do not run them blindly now that the app is in use.

Do this after the schema is applied and before staff start using the new app. **Stop entering
sales in the old app while exporting/importing** so no sale is missed.

```powershell
# Read-only export of the old Firestore project. Re-run safe.
node migration\export-firestore.mjs
# → migration\firestore-export.json   (gitignored; contains customer names/debts)
```

The export reads the eight business collections (products, product_variations, categories,
transactions, transaction_items, cash_outs, borrows, operational_expenses). It ignores the old
`settings` PIN document and the `counters` collection.

Validate the file, then import:

```powershell
node migration\import-supabase.mjs --dry-run

$env:SUPABASE_URL = 'https://<your-project-ref>.supabase.co'
$env:SUPABASE_SERVICE_ROLE_KEY = '<secret service_role key — NOT the publishable key>'
node migration\import-supabase.mjs
```

For the service role key: **Project Settings → API → Secret keys → service_role** (or the legacy
`service_role` JWT). This key is only for this import shell session — never save it into the app or
commit it. The importer refuses a key whose JWT role is not `service_role`.

What the importer does:

- Upserts rows in FK order (categories → products → variations → transactions → items → cash-outs →
  borrows → expenses), 400 rows per request.
- Preserves legacy numeric ids, so old Sheet rows and references remain aligned.
- Gives every old transaction/cash-out/borrow/expense a deterministic `client_uuid` (a replay-safe
  idempotency key).
- Calls `reset_identity_sequences()` so the next new sale continues after the highest imported id
  (this also prevents new sales ever being mistaken for old Sheet rows).
- Checks row counts against the export and fails if they don't match.
- Does **not** import the old PINs. Create Supabase Auth accounts in step 3 instead.

The import is idempotent, so a failed import can be fixed and re-run. If you had already started
entering new Supabase sales before importing, check for id collisions rather than re-running
blindly.

After import: sign in as the owner in the new app and spot-check products, stock, history and
today's dashboard. Optionally run **Settings → Resync to Sheets** once (the Sheet script skips
existing Tx IDs and fills missing ones).

## 6. Cut over / retire the old backend

1. Verify the owner and a cashier account can sign in, with the cashier unable to see Inventory or
   call admin functions.
2. Verify a test sale decrements stock and appears in History, and that marking an unpaid sale as
   paid works.
3. Stop distributing the old APK. Install the new build on shop devices (same signing key → upgrades
   the existing app and keeps the local offline queue; it is now sent to Supabase).
4. Revoke the old Firestore access: replace `firestore.rules` with `allow read, write: if false;`
   for every collection (or delete the Firebase project after a retention period). Rotate/delete
   the old Apps Script deployment if you no longer need it. The old Google Sheet itself can stay.
5. Remove `app/google-services.json` and the old Firebase project when you are satisfied.

### Rollback

Until step 4 you can roll back by reinstalling the previous APK/commit and continuing on Firestore —
the old database is not modified by the export. After cutover, rollback means re-entering records
created in Supabase or writing a reverse import; take a Supabase backup before the final switch.

## 7. Google Sheets note

The Sheets integration still works the same way: transactions are posted to `sheets-sync.gs` with
the Supabase transaction id. Because legacy ids are preserved and sequences are advanced, new ids do
not collide with old Sheet rows (including after “Delete All Data”, which deliberately does not
restart ids).

**Still outstanding from the security review:** the Apps Script URL is hardcoded in
`MainActivity.kt`, and the script is meant to be deployed as “Anyone” with no shared secret. That
endpoint can still be POSTed to by anyone who knows the URL. The Supabase migration does not change
that. Before/after cutover, restrict the script (shared secret header, `LockService`, ideally a
server-side proxy) and rotate its deployment URL. This is a separate task from the backend move.

## 8. How security is enforced

- Every table has RLS enabled. `anon` has **no** table privileges. `authenticated` gets `SELECT`
  only on most tables; direct writes exist only for single-row logs (cash-outs, borrows, expenses)
  and product deletion. Sales, items, product/variation saves, voids, deletes, clear-all and counts
  go through `SECURITY DEFINER` RPCs which re-check `public.is_admin()` / `public.is_staff()`.
- `service_role` is the server-only key used by the importer/admin scripts. It bypasses RLS by
  design and now has explicit table/sequence grants in the RLS migration — hosted projects did
  not inherit broad `service_role` defaults. Never ship that key in the app.
- A new Auth user gets a cashier profile via the `auth.users` trigger. Promote only from the SQL
  editor / service role. There is no client policy to change `role`.
- Cashiers may update/delete cash-outs only where `cashier_name = current_display_name()`. Admin
  can manage all. Use distinct display names.
- `record_sale` validates that line items sum to the supplied subtotal/total, and with
  `p_enforce_stock = true` rejects an online sale that exceeds tracked stock. Offline replays pass
  `false` (the sale already happened) and may push stock negative; this is visible in Inventory.
- `client_uuid` is a unique idempotency key for sales/logs. Offline replay derives it
  deterministically from (install id, queue row), so a retry after a crash returns the same sale
  and never deducts stock twice.
- Product edits apply the delta between the stock shown when the form opened and the new number to
  the live DB value, so a concurrent sale isn't overwritten.
- Void/delete re-check the sale status inside a row-locked transaction and restore stock only once.
- `clear_all_business_data()` does not restart identity sequences.

What RLS does **not** cover: staff accounts can read all shop data (that's the point), so give each
person their own account and disable sign-up. There is no audit log of who changed what beyond
`created_by` on new rows.

## 9. Local development (optional)

The repo has a local Supabase config; ports were moved to the 553xx range because Windows blocks
543xx here. Docker Desktop must be running.

```powershell
npx supabase@3.8.0 start          # Studio: http://127.0.0.1:55323 · API: http://127.0.0.1:55321
npx supabase@3.8.0 db reset       # re-apply migrations + seed.sql
npx supabase@3.8.0 status -o env  # local keys
npx supabase@3.8.0 stop
```

For the emulator, point `.env` at `http://10.0.2.2:55321` and the local anon key. Android blocks
cleartext HTTP by default, so local http testing needs a debug-only network-security-config; the
hosted https URL needs none. (The host/IP is illustrative — test against a hosted project for
normal use.)

Local auth users can be added in Studio (55323) or via the GoTrue admin API. Nothing in
`supabase/seed.sql` creates accounts.

## 10. Verification performed for this migration

- **Hosted deployment (25 Dec 2026):** 80 hosted assertions passed against the real project
  (Auth trigger + admin promotion, sign-in via the publishable key, anon/cashier/admin boundaries,
  catalogue RPCs, checkout stock/idempotency, oversell rejection, delta stock edits, mark-paid,
  void/delete idempotency, cash-out ownership RLS, and sequence continuation). All temporary
  users/rows were removed afterwards and counts restored to the imported baseline. Public signup
  was probed and returned `signup_disabled`. The real supabase-kt SDK also signed in to the
  hosted project, decoded imported products/transactions, called an RPC and received a Realtime
  INSERT. The three local migrations are recorded on the hosted CLI migration history (local =
  remote; `db push --dry-run` says up to date).
- `gradlew testDebugUnitTest` — green (includes a new serialization test).
- `gradlew lintDebug` — passes.
- `gradlew assembleDebug` — builds the APK.
- A local Supabase stack was started, migrations applied, and a 47-assertion script exercised:
  authenticated vs anon reads, admin/cashier RPC authorization, direct-table privilege denial,
  atomically checked checkout, idempotent replay, insufficient-stock rejection, offline replay
  allowing negative stock, delta stock edits, mark-paid, void idempotency, cash-out ownership RLS,
  clear-all authorization, and continued ids after clear.
- The real Firestore export (8,877 docs: 68 products, 4,057 transactions, 4,638 items, …) was
  validated, imported into local Supabase, count-verified and sequence-verified.
- The local Realtime publication contains all eight business tables.
- The explicit `service_role` grants added to the RLS migration were re-tested with the local
  47-assertion script after the hosted-only permission gap was found.
- **Owner web portal (25 Dec 2026):** the new admin-only analytics functions were
  applied with the other migrations on a freshly reset local Supabase stack. A 161-assertion
  integration script checked period totals, daily/weekly/monthly bucket rules, Asia/Manila
  boundaries, series/top-product/category reconciliation, all-time outstanding utang, empty ranges,
  anonymous denial, cashier denial and owner access. The React portal passed 16 unit tests, lint,
  typecheck, a production build, and 8 Playwright tests (4 × desktop + mobile, including live
  Realtime sync). Hosted checks: production `/`, `/login`, `/inventory` return HTTP 200 and the
  sign-in page renders in headless Chromium; anonymous REST calls to both new RPCs return
  `42501 permission denied for function ...` (functions present, anon correctly blocked). The real
  owner-authenticated dashboard was not automated because the owner password is private.

## 11. Current limitations / things deliberately unchanged

- **First Realtime connection:** the hosted Realtime tenant took a few seconds to initialize on
  its first-ever connection, and the initial SDK smoke run missed its first INSERT event; the
  retry after warm-up passed. The app also polls every 60 seconds and refreshes after writes, so
  a view is not left stale. If cross-device updates look delayed immediately after a long idle,
  wait a moment or reopen the screen.
- The `transactions` / `transaction_items` read flows still cap at the newest 3,000 / 10,000 rows
  (same as before). “All Time” dashboard is therefore only the last 3,000 transactions. Use SQL
  aggregates or paginate if the shop passes that volume.
- On first offline launch after installing the new app, the read cache is empty until the device
  has loaded data once. After that, Product/Inventory/History views come from the Room cache and
  queued sales keep working offline.
- No in-app user management or forgot-password email flow; manage accounts in the Supabase
  dashboard.
- The pre-existing reporting questions from `PROJECT_REVIEW.md` (two different “profit” numbers,
  History order numbers renumbered by filters, receipt custom-price display) are unchanged. This
  migration intentionally fixes the security, stock, sync and clear-all/Sheet-id defects.
- The owner web portal is live at <https://alynpos-owner-portal.vercel.app> (Vercel project
  `alynpos-owner-portal`) and its analytics RPCs are installed on hosted. It uses the explicit
  Operating snapshot definition in §12 rather than the mobile app's old profit labels. Its
  low-stock threshold is per-browser; it is not a shop-wide setting.

## 12. Owner web portal (separate repo)

- **Source:** sibling repository `../AlynPOS-Web` (React 19 + TypeScript + Vite + Tailwind CSS v4,
  TanStack Query, Recharts, `@supabase/supabase-js`). Its `README.md` is the setup, hosting,
  analytics-definition and test reference.
- **What it does:** owner-only sign-in, responsive sales analytics (date presets, trend chart, top
  products, category mix, operating snapshot, receivables/borrows, inventory snapshot), and full
  inventory management. Inventory writes reuse the existing admin RPCs; the portal does not edit
  sales or call the clear-all/import helpers.
- **Required migration:** `supabase/migrations/20261225000400_owner_web_analytics.sql`. It only
  adds two read-only `SECURITY DEFINER` RPCs (`owner_activity_bounds()`, `owner_dashboard(...)`)
  and their grants; each re-checks `is_admin()`. No table, policy, or business-data changes.
  Applied to hosted via SQL Editor on 25 Dec 2026 (owner-approved); the two functions are installed
  and anon-denial was verified. For a fresh project use Supabase SQL Editor or
  `npx supabase@3.8.0 db push` from this repo to apply it.
- **Live deployment:** <https://alynpos-owner-portal.vercel.app> on Vercel production (project
  `alynpos-owner-portal`). Vercel has `VITE_SUPABASE_URL` and the project's **publishable** key
  (`VITE_SUPABASE_ANON_KEY`) for Production, Preview, and Development; never a
  `service_role`/secret key. The existing owner Auth account signs in; new accounts default to
  `cashier` and are rejected with an owner-only screen / `not_authorized` RPC error.
- **Local verification (25 Dec 2026):** all four migrations applied on a local stack; 161
  analytics assertions; 16 unit tests; 8 Playwright tests across desktop and Pixel 7 viewports;
  ESLint, `tsc --noEmit` and production build all clean. No hosted rows or users were touched.
  **Final manual check:** the owner signs in once at the live URL with the existing owner account.
