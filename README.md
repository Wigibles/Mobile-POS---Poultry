# 🐓 Alyn's Poultry Supply — Mobile POS

A cloud-synced point-of-sale application built for poultry supply businesses in the Philippines. Manage inventory, process sales, track customer debts, and view real-time analytics — all from your Android phone.

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android-green?logo=android" />
  <img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin" />
  <img src="https://img.shields.io/badge/Jetpack_Compose-UI-4285F4?logo=jetpackcompose" />
  <img src="https://img.shields.io/badge/Supabase-Postgres_%2B_Auth_%2B_Realtime-3ECF8E?logo=supabase" />
</p>

> **Backend migration:** This app now uses **Supabase** (PostgreSQL + Auth + Realtime) instead of Firebase
> Firestore. Start with [SUPABASE_SETUP.md](SUPABASE_SETUP.md) — it covers creating the project, applying the
> migrations, staff accounts/roles, app config, and moving existing Firestore data. The old security review
> is in [PROJECT_REVIEW.md](PROJECT_REVIEW.md).

> **Hosted status:** the AlynPOS Supabase project is provisioned — the three original POS migrations
> plus the owner portal's additive analytics migration applied, 8,877 Firestore records imported,
> public sign-up off, and the owner account created as `admin`.
> `.env` is populated (gitignored) and the debug APK is built with it. The owner has changed the
> temporary password. Any cashier accounts, device rollout and locking down the old
> Firestore/Apps Script remain. See [SUPABASE_SETUP.md](SUPABASE_SETUP.md) for the full status.

**Download the app:** <https://lbnzwsyueondedxwcnvi.supabase.co/storage/v1/object/public/downloads/AlynPOS.apk>
(debug build, hosted Supabase backend; this link is public and can be shared with staff).

**Owner web portal (separate repo):** a responsive owner portal for analytics and inventory
management lives in the sibling repository `AlynPOS-Web` (React + TypeScript + Vite), connected to
the same Supabase project. It is **live at <https://alynpos-owner-portal.vercel.app>**. Its additive
analytics migration (`supabase/migrations/20261225000400_owner_web_analytics.sql`) is applied to
the hosted project. Sign in with the existing owner account. See
[SUPABASE_SETUP.md §12](SUPABASE_SETUP.md#12-owner-web-portal-separate-repo).

---

## ✨ Features

### 🛒 Point of Sale
- **Tap-to-add** product grid — single tap for instant cart addition
- **Multi-variant support** — per Kilo, 50kg Bag, half Kilo with automatic stock multiplier deduction
- **Swipe-up cart** — bottom sheet shows running order with quantity controls
- **Paid / Unpaid** — mark transactions as cash or customer debt tab
- **Customer autocomplete** — suggests previous customer names for unpaid orders
- **Stock-aware checkout** — online sales that exceed tracked stock are rejected atomically
- **Custom price** — optional manual price per cart line

### 📦 Inventory Management
- **CRUD products** with multiple pricing variants (name, price, stock multiplier)
- **Category system** — filter products, create categories inline while adding products
- **Low stock alerts** — dashboard highlights products below threshold
- **Delete confirmation** — prevents accidental product removal
- **Safe stock edits** — edits apply a delta so another device's sale isn't overwritten

### 💰 Debt Tracking
- **Unpaid totals** — total receivables, unpaid order count, oldest debt age at a glance
- **Aging display** — shows days since order; overdue (>30 days) flagged in red
- **Customer profiles** — searchable customer list with full debt history per customer
- **One-tap settlement** — mark individual orders as paid from any view

### 📊 Analytics Dashboard
- **Today's Sales** — total, paid, unpaid, transaction count, average ticket size
- **Sales chart** — toggle between day, 7-day, 30-day, month-to-date and yearly views
- **Low stock products** — quick glance at items needing restock
- **Store operations** — store expenses, employee cash-outs and FIFO capital-recovery cycles (admin)

### 🔄 Cloud sync (Supabase)
- **Real-time multi-device** — Postgres changes stream to every signed-in device
- **Email + password accounts** — Supabase Auth; roles (`admin` / `cashier`) enforced by Postgres RLS
- **Offline queue** — sales, cash-outs, borrows and expenses are stored in Room and replayed idempotently
- **Offline read cache** — products/history stay available from the last loaded snapshot
- **Atomic checkout** — sale + items + stock movement in one Postgres function
- **Google Sheets export** — transactions mirrored to a Google Sheet via Apps Script

### ⚙️ Settings
- **Resync to Sheets** — re-send transactions to the Google Sheet (skips existing ids)
- **Change password** — for the signed-in account
- **Delete all data** — admin-only wipe of business records (ids continue, so the Sheet never reuses old ids)

---

## 🏗 Tech Stack

| Layer | Technology |
|---|---|
| UI | Jetpack Compose (Material 3) |
| Architecture | MVVM + repository pattern |
| Cloud backend | Supabase — Postgres, PostgREST, Auth, Realtime |
| Android client | supabase-kt 3.2.6 (Postgrest, Auth, Realtime), Ktor OkHttp |
| Local state | Room (offline queue + cached collections), DataStore (auth profile cache) |
| Build System | Gradle KTS + Version Catalog |
| Min SDK | Android 7.0 (API 24) |
| Target SDK | Android 16 (API 36) |

---

## 🚀 Setup

**This working tree is already set up** against the hosted project: the database is provisioned,
data is imported, the owner account exists and `.env` contains the hosted URL + publishable key,
so you only need to rebuild/install the APK. The remaining checklist and the fresh-project
instructions are in **[SUPABASE_SETUP.md](SUPABASE_SETUP.md)**.

For a fresh project:

1. Create a Supabase project and apply all four migrations in `supabase/migrations/` (CLI
   `supabase db push`, or paste them into the SQL editor in order). The first three are the POS
   schema/functions/RLS; the fourth is the owner portal's admin-only analytics file.
2. Turn **off** public sign-ups, create the owner + cashier users in Supabase Auth, and promote the
   owner via `supabase/snippets/promote_admin.sql`.
3. Copy `.env.example` → `.env` and set `SUPABASE_URL` + `SUPABASE_ANON_KEY` (publishable key only —
   never the `service_role`/secret key).
4. `.\gradlew.bat assembleDebug` → install `app/build/outputs/apk/debug/app-debug.apk`.

Full instructions, the data-import steps, role matrix and security model are in
**[SUPABASE_SETUP.md](SUPABASE_SETUP.md)**.

**Moving existing data:** `node migration/export-firestore.mjs` (read-only Firestore → gitignored
JSON), then `node migration/import-supabase.mjs` with `SUPABASE_URL` + `SUPABASE_SERVICE_ROLE_KEY`
in the shell. Counts are verified and identity sequences are advanced past legacy ids.
`app/google-services.json` is no longer needed by the app (only the export script reads it).

**Release signing:** `app/build.gradle.kts` expects a keystore from `KEYSTORE_PATH`
(default `my-upload-key.jks` in the project root) with `STORE_PASSWORD` / `KEY_PASSWORD` env vars.

---

## 📱 Screens

| Screen | Purpose |
|---|---|
| **POS Mode** | Product grid with tap-to-add, cart bottom sheet, checkout |
| **Inventory** | Admin: manage products, categories, pricing variants and stock |
| **Transaction History** | All/unpaid transactions with filters, date picker, customer profiles |
| **Dashboard** | Sales stats, charts, low stock alerts, settings |
| **Expenses & Operations** | Employee cash-outs (everyone) and store profit/recovery views (admin) |
| **Login** | Supabase Auth email + password |

---

## 📂 Project Structure

```
app/src/main/java/com/example/
├── data/
│   ├── Entities.kt                 # @Serializable data models (snake_case column mapping)
│   ├── SupabasePOSRepository.kt    # PostgREST + Realtime flows, RPC calls, offline sync
│   ├── SupabaseAuthManager.kt      # Auth sign-in/out, role profile, session cache
│   ├── SupabaseClientProvider.kt   # createSupabaseClient + BuildConfig config
│   ├── SheetSyncManager.kt         # Google Sheets queue/export
│   ├── NetworkMonitor.kt
│   └── local/                      # Room pending queue + cached collections
├── viewmodel/POSViewModel.kt
├── ui/screens/                     # Compose screens
└── MainActivity.kt
supabase/
├── config.jsonc
├── migrations/                     # schema, functions/RPCs, RLS + Realtime publication
└── snippets/promote_admin.sql
migration/
├── export-firestore.mjs
└── import-supabase.mjs
```

---

## 🤝 Sharing with workers

1. Create a Supabase Auth user for each worker (Authentication → Users). They start as `cashier`.
2. Give them the new APK and their email + password.
3. All devices sign in to the same project. Cashiers can sell, mark paid and read; Inventory,
   voids/deletes, borrows, store expenses and data wipe are admin-only — enforced in the database.

## Tests

```powershell
.\gradlew.bat testDebugUnitTest   # calculation + serialization unit tests
.\gradlew.bat lintDebug
.\gradlew.bat assembleDebug
```

The database schema/RPCs/RLS were verified against a local Supabase stack (47 assertions) and the
hosted project (80 assertions plus a real supabase-kt sign-in/read/Realtime smoke test); see
`SUPABASE_SETUP.md` §10 for what was covered. `SUPABASE_SETUP.md` is the source of truth for the
current architecture details.

---

Built for **Alyn's Poultry Supply** 🇵🇭
