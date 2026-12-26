-- Alyn's Poultry POS — Row Level Security, privileges, Realtime publication
-- =============================================================================
-- Security model:
--   * Every table is inaccessible to `anon` — the publishable key alone cannot
--     read or write anything.
--   * Only signed-in users with a public.profiles row ("staff") can read.
--   * Admin vs cashier is decided in the database (public.is_admin()), never
--     by the app UI.
--   * Sales / items / product writes go through the RPCs (migration 2), which
--     re-check the role and keep multi-row writes atomic.
-- =============================================================================

alter table public.profiles               enable row level security;
alter table public.categories             enable row level security;
alter table public.products               enable row level security;
alter table public.product_variations     enable row level security;
alter table public.transactions           enable row level security;
alter table public.transaction_items      enable row level security;
alter table public.cash_outs              enable row level security;
alter table public.borrows                enable row level security;
alter table public.operational_expenses   enable row level security;

-- ── Table / sequence privileges ─────────────────────────────────────────────
-- Supabase's default privileges grant ALL on new public tables to anon and
-- authenticated. Strip those first; the grants below are the whole allow-list.
revoke all on table
    public.profiles, public.categories, public.products, public.product_variations,
    public.transactions, public.transaction_items, public.cash_outs,
    public.borrows, public.operational_expenses
from anon, authenticated;

revoke all on all sequences in schema public from anon, authenticated;

grant select on table
    public.profiles, public.categories, public.products, public.product_variations,
    public.transactions, public.transaction_items, public.cash_outs,
    public.borrows, public.operational_expenses
to authenticated;

-- Direct table writes are only needed for the single-row logs and for deleting
-- a product (its variations cascade). Everything else is RPC-only.
grant insert, update, delete on table public.cash_outs, public.borrows, public.operational_expenses
to authenticated;
grant delete on table public.products to authenticated;

grant usage, select on all sequences in schema public to authenticated;

-- The trusted server-side service_role bypasses RLS, but it still needs table
-- privileges. Hosted projects did not inherit broad defaults here, so spell
-- them out for the import/admin scripts instead of relying on local defaults.
grant all on table
    public.profiles, public.categories, public.products, public.product_variations,
    public.transactions, public.transaction_items, public.cash_outs,
    public.borrows, public.operational_expenses
to service_role;

grant all on all sequences in schema public to service_role;

-- ── Profiles ────────────────────────────────────────────────────────────────
create policy profiles_select_staff
    on public.profiles for select
    to authenticated
    using (public.is_staff());

create policy profiles_admin_update
    on public.profiles for update
    to authenticated
    using (public.is_admin())
    with check (public.is_admin());

-- (No client INSERT/DELETE policy: the auth.users trigger creates the profile;
--  only SQL-editor/admin-API actions can remove accounts.)

-- ── Catalogue: staff read, admin write ──────────────────────────────────────
create policy categories_select_staff
    on public.categories for select to authenticated
    using (public.is_staff());
create policy categories_admin_write
    on public.categories for all to authenticated
    using (public.is_admin())
    with check (public.is_admin());

create policy products_select_staff
    on public.products for select to authenticated
    using (public.is_staff());
create policy products_admin_write
    on public.products for all to authenticated
    using (public.is_admin())
    with check (public.is_admin());

create policy product_variations_select_staff
    on public.product_variations for select to authenticated
    using (public.is_staff());
create policy product_variations_admin_write
    on public.product_variations for all to authenticated
    using (public.is_admin())
    with check (public.is_admin());

-- ── Sales: staff read; only the RPCs write ──────────────────────────────────
create policy transactions_select_staff
    on public.transactions for select to authenticated
    using (public.is_staff());

create policy transaction_items_select_staff
    on public.transaction_items for select to authenticated
    using (public.is_staff());

-- ── Cash-outs: staff read; cashier may change only entries in their own name ─
create policy cash_outs_select_staff
    on public.cash_outs for select to authenticated
    using (public.is_staff());

create policy cash_outs_insert_staff
    on public.cash_outs for insert to authenticated
    with check (
        public.is_admin()
        or cashier_name = public.current_display_name()
    );

create policy cash_outs_update_staff
    on public.cash_outs for update to authenticated
    using (
        public.is_admin()
        or cashier_name = public.current_display_name()
    )
    with check (
        public.is_admin()
        or cashier_name = public.current_display_name()
    );

create policy cash_outs_delete_staff
    on public.cash_outs for delete to authenticated
    using (
        public.is_admin()
        or cashier_name = public.current_display_name()
    );

-- ── Borrows and store expenses: staff read, admin write ─────────────────────
create policy borrows_select_staff
    on public.borrows for select to authenticated
    using (public.is_staff());
create policy borrows_admin_write
    on public.borrows for all to authenticated
    using (public.is_admin())
    with check (public.is_admin());

create policy operational_expenses_select_staff
    on public.operational_expenses for select to authenticated
    using (public.is_staff());
create policy operational_expenses_admin_write
    on public.operational_expenses for all to authenticated
    using (public.is_admin())
    with check (public.is_admin());

-- ── Function privileges ─────────────────────────────────────────────────────
-- Role helpers are called by the RLS policies above.
revoke all on function public.is_staff() from public, anon;
revoke all on function public.is_admin() from public, anon;
revoke all on function public.current_display_name() from public, anon;
grant execute on function public.is_staff() to authenticated;
grant execute on function public.is_admin() to authenticated;
grant execute on function public.current_display_name() to authenticated;

-- Business RPCs: signed-in staff only (each function also checks the role).
revoke all on function public.record_sale(uuid, text, bigint, text, numeric, numeric, numeric, numeric, jsonb, boolean) from public, anon;
revoke all on function public.mark_transaction_paid(integer) from public, anon;
revoke all on function public.void_transaction(integer) from public, anon;
revoke all on function public.delete_transaction(integer) from public, anon;
revoke all on function public.clear_all_business_data() from public, anon;
revoke all on function public.count_all_records() from public, anon;
revoke all on function public.create_category(text) from public, anon;
revoke all on function public.delete_category(integer) from public, anon;
revoke all on function public.create_product(text, text, double precision, text, jsonb) from public, anon;
revoke all on function public.update_product(integer, text, text, text, double precision, double precision, jsonb) from public, anon;

grant execute on function public.record_sale(uuid, text, bigint, text, numeric, numeric, numeric, numeric, jsonb, boolean) to authenticated;
grant execute on function public.mark_transaction_paid(integer) to authenticated;
grant execute on function public.void_transaction(integer) to authenticated;
grant execute on function public.delete_transaction(integer) to authenticated;
grant execute on function public.clear_all_business_data() to authenticated;
grant execute on function public.count_all_records() to authenticated;
grant execute on function public.create_category(text) to authenticated;
grant execute on function public.delete_category(integer) to authenticated;
grant execute on function public.create_product(text, text, double precision, text, jsonb) to authenticated;
grant execute on function public.update_product(integer, text, text, text, double precision, double precision, jsonb) to authenticated;

-- Import-only helper: never callable with the app's publishable key.
revoke all on function public.reset_identity_sequences() from public, anon, authenticated;
grant execute on function public.reset_identity_sequences() to service_role;

-- Trigger function: invoked by the auth.users trigger, not by clients.
revoke all on function public.handle_new_user() from public, anon, authenticated;

-- ── Realtime ────────────────────────────────────────────────────────────────
-- The app subscribes to postgres_changes for these tables (RLS still applies
-- to each subscriber). Without this, Realtime events are never delivered and
-- screens only refresh on the polling fallback / local writes.
alter table public.products             replica identity full;
alter table public.product_variations   replica identity full;
alter table public.categories           replica identity full;
alter table public.transactions         replica identity full;
alter table public.transaction_items    replica identity full;
alter table public.cash_outs            replica identity full;
alter table public.borrows              replica identity full;
alter table public.operational_expenses replica identity full;

do $$
declare
    t text;
begin
    if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
        foreach t in array array[
            'products', 'product_variations', 'categories', 'transactions',
            'transaction_items', 'cash_outs', 'borrows', 'operational_expenses'
        ]
        loop
            if not exists (
                select 1
                from pg_publication_tables pt
                where pt.pubname = 'supabase_realtime'
                  and pt.schemaname = 'public'
                  and pt.tablename = t
            ) then
                execute format('alter publication supabase_realtime add table public.%I', t);
            end if;
        end loop;
    end if;
end;
$$;
