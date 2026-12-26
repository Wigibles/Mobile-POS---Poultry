-- Alyn's Poultry POS — database functions (RPCs)
-- =============================================================================
-- All multi-row writes go through these SECURITY DEFINER functions so the
-- client cannot leave a sale without its items/stock movement, or edit a
-- total after the fact. Every function re-checks the caller's role from
-- public.profiles — the app's UI gating is not trusted.
-- =============================================================================

-- ── Role helpers (used in RLS policies and the RPCs below) ──────────────────
create or replace function public.is_staff()
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
    select exists (select 1 from public.profiles p where p.id = auth.uid());
$$;

create or replace function public.is_admin()
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
    select exists (
        select 1 from public.profiles p
        where p.id = auth.uid() and p.role = 'admin'
    );
$$;

create or replace function public.current_display_name()
returns text
language sql
stable
security definer
set search_path = public, pg_temp
as $$
    select p.display_name from public.profiles p where p.id = auth.uid();
$$;

-- ── Checkout ────────────────────────────────────────────────────────────────
-- Creates the sale, its line items and decrements tracked stock in ONE
-- transaction. Idempotent on (client_uuid): retrying an offline sync returns
-- the original sale id and never deducts stock twice.
--
-- p_enforce_stock = true  → online checkout: reject if any tracked product
--                            doesn't have enough stock.
-- p_enforce_stock = false → offline replay: the sale already happened at the
--                            counter, so record it and allow stock to go
--                            negative rather than losing the sale.
create or replace function public.record_sale(
    p_client_uuid uuid,
    p_customer_name text,
    p_timestamp bigint,
    p_status text,
    p_subtotal numeric,
    p_tax numeric,
    p_discount numeric,
    p_total_amount numeric,
    p_items jsonb,
    p_enforce_stock boolean default true
)
returns table(sale_id integer)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_sale_id integer;
    v_expected numeric;
    v_stock record;
begin
    if not public.is_staff() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    if p_client_uuid is null then
        raise exception 'client_uuid_required';
    end if;
    if p_timestamp is null or p_timestamp <= 0 then
        raise exception 'sale_timestamp_required';
    end if;
    if p_status not in ('PAID', 'UNPAID') then
        raise exception 'invalid_sale_status';
    end if;
    if p_status = 'UNPAID' and coalesce(btrim(p_customer_name), '') = '' then
        raise exception 'customer_name_required';
    end if;
    if p_subtotal is null or p_tax is null or p_discount is null or p_total_amount is null then
        raise exception 'sale_amounts_required';
    end if;
    if p_items is null or jsonb_typeof(p_items) <> 'array' or jsonb_array_length(p_items) = 0 then
        raise exception 'sale_items_required';
    end if;

    -- Idempotency: an earlier attempt with this client_uuid already committed.
    select t.id into v_sale_id
    from public.transactions t
    where t.client_uuid = p_client_uuid;
    if v_sale_id is not null then
        return query select v_sale_id as sale_id;
        return;
    end if;

    -- Shape / sign validation of line items.
    if exists (
        select 1
        from jsonb_to_recordset(p_items) as x(
            product_id integer,
            product_name text,
            variation_name text,
            price numeric,
            quantity double precision,
            multiplier double precision
        )
        where x.product_id is null
           or x.product_name is null
           or x.variation_name is null
           or x.price is null or x.price < 0
           or x.quantity is null or x.quantity <= 0
           or x.multiplier is null or x.multiplier <= 0
    ) then
        raise exception 'invalid_sale_item';
    end if;

    -- The client-supplied totals must agree with the line items.
    select coalesce(sum(x.price * x.quantity), 0)
    into v_expected
    from jsonb_to_recordset(p_items) as x(price numeric, quantity double precision);
    v_expected := round(v_expected, 2);

    if abs(v_expected - p_subtotal) > 0.01 then
        raise exception 'sale_subtotal_mismatch';
    end if;
    if abs(round(p_subtotal + p_tax - p_discount, 2) - p_total_amount) > 0.01 then
        raise exception 'sale_total_mismatch';
    end if;

    -- Online checkout: make sure tracked stock is sufficient before writing.
    if p_enforce_stock then
        for v_stock in
            select p.id, p.name, p.supply_count,
                   sum(x.quantity * x.multiplier) as needed
            from jsonb_to_recordset(p_items) as x(
                product_id integer,
                quantity double precision,
                multiplier double precision
            )
            join public.products p on p.id = x.product_id
            where p.supply_count is not null
            group by p.id, p.name, p.supply_count
        loop
            if v_stock.supply_count + 0.0001 < v_stock.needed then
                raise exception
                    'insufficient_stock: % has % left, this sale needs %',
                    v_stock.name, v_stock.supply_count, v_stock.needed;
            end if;
        end loop;
    end if;

    insert into public.transactions (
        client_uuid, customer_name, timestamp, status,
        subtotal, tax, discount, total_amount, created_by
    ) values (
        p_client_uuid,
        nullif(btrim(coalesce(p_customer_name, '')), ''),
        p_timestamp,
        p_status,
        round(p_subtotal, 2),
        round(p_tax, 2),
        round(p_discount, 2),
        round(p_total_amount, 2),
        auth.uid()
    )
    returning public.transactions.id into v_sale_id;

    insert into public.transaction_items (
        transaction_id, product_id, product_name, variation_name, price, quantity, multiplier
    )
    select v_sale_id, x.product_id, x.product_name, x.variation_name,
           round(x.price, 2), x.quantity, x.multiplier
    from jsonb_to_recordset(p_items) as x(
        product_id integer,
        product_name text,
        variation_name text,
        price numeric,
        quantity double precision,
        multiplier double precision
    );

    update public.products p
    set supply_count = p.supply_count - agg.qty,
        updated_at = now()
    from (
        select x.product_id, sum(x.quantity * x.multiplier) as qty
        from jsonb_to_recordset(p_items) as x(
            product_id integer,
            quantity double precision,
            multiplier double precision
        )
        group by x.product_id
    ) agg
    where p.id = agg.product_id
      and p.supply_count is not null;

    return query select v_sale_id as sale_id;
end;
$$;

-- ── Mark an unpaid sale as paid ─────────────────────────────────────────────
-- Staff may do this. A stale screen can't turn a VOIDED sale back into PAID.
create or replace function public.mark_transaction_paid(p_transaction_id integer)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    if not public.is_staff() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    update public.transactions t
    set status = 'PAID',
        settled_timestamp = (extract(epoch from clock_timestamp()) * 1000)::bigint
    where t.id = p_transaction_id
      and t.status = 'UNPAID';

    if found then
        return;
    end if;

    if exists (select 1 from public.transactions t where t.id = p_transaction_id and t.status = 'PAID') then
        return; -- idempotent retry
    end if;
    if exists (select 1 from public.transactions t where t.id = p_transaction_id and t.status = 'VOIDED') then
        raise exception 'transaction_voided';
    end if;
    raise exception 'transaction_not_found';
end;
$$;

-- ── Void a sale (admin only) and restore its stock exactly once ─────────────
create or replace function public.void_transaction(p_transaction_id integer)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_status text;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    select t.status into v_status
    from public.transactions t
    where t.id = p_transaction_id
    for update;

    if not found then
        raise exception 'transaction_not_found';
    end if;
    if v_status = 'VOIDED' then
        return; -- already voided; do not restore stock twice
    end if;

    update public.transactions t set status = 'VOIDED' where t.id = p_transaction_id;

    update public.products p
    set supply_count = p.supply_count + agg.qty,
        updated_at = now()
    from (
        select ti.product_id, sum(ti.quantity * ti.multiplier) as qty
        from public.transaction_items ti
        where ti.transaction_id = p_transaction_id
        group by ti.product_id
    ) agg
    where p.id = agg.product_id
      and p.supply_count is not null;
end;
$$;

-- ── Delete a sale (admin only), restoring stock if it wasn't already voided ─
create or replace function public.delete_transaction(p_transaction_id integer)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_status text;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    select t.status into v_status
    from public.transactions t
    where t.id = p_transaction_id
    for update;

    if not found then
        return;
    end if;

    if v_status <> 'VOIDED' then
        update public.products p
        set supply_count = p.supply_count + agg.qty,
            updated_at = now()
        from (
            select ti.product_id, sum(ti.quantity * ti.multiplier) as qty
            from public.transaction_items ti
            where ti.transaction_id = p_transaction_id
            group by ti.product_id
        ) agg
        where p.id = agg.product_id
          and p.supply_count is not null;
    end if;

    delete from public.transactions t where t.id = p_transaction_id; -- items cascade
end;
$$;

-- ── Admin settings: destructive wipe / record count ─────────────────────────
-- Deliberately does NOT restart identity sequences. The Google Sheet keeps
-- old transaction ids; continuing the sequence avoids "new" sales being
-- mistaken for old rows by the Sheet's de-duplicator.
create or replace function public.clear_all_business_data()
returns table(deleted bigint)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_total bigint;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    select
        (select count(*) from public.products) +
        (select count(*) from public.product_variations) +
        (select count(*) from public.categories) +
        (select count(*) from public.transactions) +
        (select count(*) from public.transaction_items) +
        (select count(*) from public.cash_outs) +
        (select count(*) from public.borrows) +
        (select count(*) from public.operational_expenses)
    into v_total;

    truncate table
        public.transaction_items,
        public.transactions,
        public.product_variations,
        public.products,
        public.categories,
        public.cash_outs,
        public.borrows,
        public.operational_expenses;

    return query select v_total as deleted;
end;
$$;

create or replace function public.count_all_records()
returns table(total bigint)
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
begin
    if not public.is_staff() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    return query
    select
        (select count(*) from public.products) +
        (select count(*) from public.product_variations) +
        (select count(*) from public.categories) +
        (select count(*) from public.transactions) +
        (select count(*) from public.transaction_items) +
        (select count(*) from public.cash_outs) +
        (select count(*) from public.borrows) +
        (select count(*) from public.operational_expenses) as total;
end;
$$;

-- ── Categories ──────────────────────────────────────────────────────────────
create or replace function public.create_category(p_name text)
returns table(created boolean)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_name text := btrim(coalesce(p_name, ''));
    v_rows integer := 0;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if v_name = '' then
        raise exception 'category_name_required';
    end if;
    if exists (select 1 from public.categories c where lower(c.name) = lower(v_name)) then
        return query select false as created;
        return;
    end if;

    insert into public.categories (name) values (v_name)
    on conflict do nothing;
    get diagnostics v_rows = row_count;

    return query select (v_rows > 0) as created;
end;
$$;

create or replace function public.delete_category(p_category_id integer)
returns table(deleted boolean)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_name text;
    v_rows integer := 0;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    select c.name into v_name from public.categories c where c.id = p_category_id;
    if not found then
        return query select false as deleted;
        return;
    end if;
    if exists (select 1 from public.products p where lower(p.category) = lower(v_name)) then
        return query select false as deleted;
        return;
    end if;

    delete from public.categories c where c.id = p_category_id;
    get diagnostics v_rows = row_count;

    return query select (v_rows > 0) as deleted;
end;
$$;

-- ── Products ────────────────────────────────────────────────────────────────
create or replace function public.create_product(
    p_name text,
    p_category text,
    p_supply_count double precision,
    p_image_uri text,
    p_variations jsonb
)
returns table(product_id integer)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_name text := btrim(coalesce(p_name, ''));
    v_category text := btrim(coalesce(p_category, ''));
    v_product_id integer;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if v_name = '' or v_category = '' then
        raise exception 'product_name_and_category_required';
    end if;
    if p_variations is null or jsonb_typeof(p_variations) <> 'array' or jsonb_array_length(p_variations) = 0 then
        raise exception 'product_variations_required';
    end if;
    if exists (
        select 1
        from jsonb_to_recordset(p_variations) as v(name text, price numeric, multiplier double precision)
        where v.name is null or btrim(v.name) = ''
           or v.price is null or v.price < 0
           or v.multiplier is null or v.multiplier <= 0
    ) then
        raise exception 'invalid_product_variation';
    end if;

    insert into public.categories (name) values (v_category) on conflict do nothing;

    insert into public.products (name, category, supply_count, image_uri)
    values (v_name, v_category, p_supply_count, p_image_uri)
    returning public.products.id into v_product_id;

    insert into public.product_variations (product_id, name, price, multiplier)
    select v_product_id, btrim(v.name), round(v.price, 2), v.multiplier
    from jsonb_to_recordset(p_variations) as v(name text, price numeric, multiplier double precision);

    return query select v_product_id as product_id;
end;
$$;

-- Updates product metadata + replaces its variation rows atomically.
-- Stock semantics (fixes the stale-form overwrite):
--   * old and new both numeric → apply the *difference* to the live stock in
--     the DB, so a sale made on another device while the form was open is not
--     clobbered.
--   * stock tracking was off / is being switched on or off → use the entered
--     value as the new absolute stock.
create or replace function public.update_product(
    p_id integer,
    p_name text,
    p_category text,
    p_image_uri text,
    p_original_supply_count double precision,
    p_new_supply_count double precision,
    p_variations jsonb
)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_name text := btrim(coalesce(p_name, ''));
    v_category text := btrim(coalesce(p_category, ''));
    v_current double precision;
    v_new double precision;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if v_name = '' or v_category = '' then
        raise exception 'product_name_and_category_required';
    end if;
    if p_variations is null or jsonb_typeof(p_variations) <> 'array' or jsonb_array_length(p_variations) = 0 then
        raise exception 'product_variations_required';
    end if;
    if exists (
        select 1
        from jsonb_to_recordset(p_variations) as v(name text, price numeric, multiplier double precision)
        where v.name is null or btrim(v.name) = ''
           or v.price is null or v.price < 0
           or v.multiplier is null or v.multiplier <= 0
    ) then
        raise exception 'invalid_product_variation';
    end if;

    select p.supply_count into v_current
    from public.products p
    where p.id = p_id
    for update;
    if not found then
        raise exception 'product_not_found';
    end if;

    if p_new_supply_count is null then
        v_new := null;
    elsif p_original_supply_count is null or v_current is null then
        v_new := p_new_supply_count;
    else
        v_new := v_current + (p_new_supply_count - p_original_supply_count);
    end if;

    insert into public.categories (name) values (v_category) on conflict do nothing;

    update public.products p
    set name = v_name,
        category = v_category,
        image_uri = p_image_uri,
        supply_count = v_new,
        updated_at = now()
    where p.id = p_id;

    delete from public.product_variations v where v.product_id = p_id;

    insert into public.product_variations (product_id, name, price, multiplier)
    select p_id, btrim(v.name), round(v.price, 2), v.multiplier
    from jsonb_to_recordset(p_variations) as v(name text, price numeric, multiplier double precision);
end;
$$;

-- ── Import helper (service_role only; used by migration/import-supabase.mjs) ─
-- Advances every identity sequence past the highest imported legacy id.
create or replace function public.reset_identity_sequences()
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    if auth.role() <> 'service_role' then
        raise exception 'service_role_required' using errcode = '42501';
    end if;

    perform setval(pg_get_serial_sequence('public.categories', 'id'),
                   coalesce((select max(c.id) from public.categories c), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.products', 'id'),
                   coalesce((select max(p.id) from public.products p), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.product_variations', 'id'),
                   coalesce((select max(v.id) from public.product_variations v), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.transactions', 'id'),
                   coalesce((select max(t.id) from public.transactions t), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.transaction_items', 'id'),
                   coalesce((select max(i.id) from public.transaction_items i), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.cash_outs', 'id'),
                   coalesce((select max(c.id) from public.cash_outs c), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.borrows', 'id'),
                   coalesce((select max(b.id) from public.borrows b), 0) + 1, false);
    perform setval(pg_get_serial_sequence('public.operational_expenses', 'id'),
                   coalesce((select max(e.id) from public.operational_expenses e), 0) + 1, false);
end;
$$;
