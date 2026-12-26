-- AlynPOS owner web portal — Phase 1 operational & customer utang read models
-- =============================================================================
-- Additive, read-only, admin-only RPCs powering the owner web portal's:
--   * Customers / Utang tab (per-customer unpaid, paid, settled-utang, and
--     returned/voided goods ledger with both goods-taken and payment dates)
--   * Server-paginated Transactions inspector (beyond the mobile 3,000 window)
--   * Per-borrower summary for family borrows
--
-- Security:
--   * Every function is SECURITY DEFINER with search_path = public, pg_temp.
--   * Every function re-checks public.is_admin() and raises 42501 otherwise.
--   * EXECUTE is revoked from PUBLIC/anon and granted only to authenticated.
--   * Functions are SELECT-only; mutations reuse existing RPCs/RLS:
--       mark_transaction_paid(id), void_transaction(id), delete_transaction(id)
--       and admin table writes on borrows / cash_outs / operational_expenses.
-- =============================================================================

-- ── 1. Grouped customer credit (utang) directory ────────────────────────────
-- Groups all named transactions by lower(btrim(customer_name)) so recurring
-- creditors like "Maria" and "maria " roll up into one profile.
create or replace function public.owner_utang_customers()
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_result jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    with named as (
        select
            lower(btrim(t.customer_name)) as customer_key,
            btrim(t.customer_name) as clean_name,
            t.id,
            t.status,
            t.total_amount,
            t."timestamp",
            t.settled_timestamp
        from public.transactions t
        where btrim(coalesce(t.customer_name, '')) <> ''
    ),
    latest_names as (
        select distinct on (n.customer_key)
            n.customer_key,
            n.clean_name as display_name
        from named n
        order by n.customer_key, n."timestamp" desc, n.id desc
    ),
    variants as (
        select
            n.customer_key,
            array_agg(distinct n.clean_name order by n.clean_name) as name_variants
        from named n
        group by n.customer_key
    ),
    agg as (
        select
            n.customer_key,
            coalesce(sum(n.total_amount) filter (where n.status = 'UNPAID'), 0)::numeric as unpaid_total,
            count(*) filter (where n.status = 'UNPAID') as unpaid_count,
            coalesce(sum(n.total_amount) filter (where n.status = 'PAID'), 0)::numeric as paid_total,
            count(*) filter (where n.status = 'PAID') as paid_count,
            coalesce(
                sum(n.total_amount) filter (where n.status = 'PAID' and n.settled_timestamp is not null),
                0
            )::numeric as settled_utang_total,
            count(*) filter (where n.status = 'PAID' and n.settled_timestamp is not null) as settled_utang_count,
            coalesce(sum(n.total_amount) filter (where n.status = 'VOIDED'), 0)::numeric as voided_total,
            count(*) filter (where n.status = 'VOIDED') as voided_count,
            min(n."timestamp") filter (where n.status = 'UNPAID') as oldest_unpaid_ms,
            max(n."timestamp") filter (where n.status = 'UNPAID') as newest_unpaid_ms,
            max(coalesce(n.settled_timestamp, n."timestamp")) filter (where n.status = 'PAID') as last_payment_ms,
            max(n.settled_timestamp) filter (
                where n.status = 'PAID' and n.settled_timestamp is not null
            ) as last_settled_utang_ms,
            max(greatest(n."timestamp", coalesce(n.settled_timestamp, n."timestamp"))) as last_activity_ms
        from named n
        group by n.customer_key
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'customer_key', a.customer_key,
                'display_name', ln.display_name,
                'name_variants', to_jsonb(v.name_variants),
                'unpaid_total', a.unpaid_total,
                'unpaid_count', a.unpaid_count,
                'paid_total', a.paid_total,
                'paid_count', a.paid_count,
                'settled_utang_total', a.settled_utang_total,
                'settled_utang_count', a.settled_utang_count,
                'voided_total', a.voided_total,
                'voided_count', a.voided_count,
                'oldest_unpaid_ms', a.oldest_unpaid_ms,
                'newest_unpaid_ms', a.newest_unpaid_ms,
                'last_payment_ms', a.last_payment_ms,
                'last_settled_utang_ms', a.last_settled_utang_ms,
                'last_activity_ms', a.last_activity_ms
            )
            order by
                (a.unpaid_count > 0) desc,
                a.unpaid_total desc,
                a.oldest_unpaid_ms asc nulls last,
                a.last_activity_ms desc,
                ln.display_name asc
        ),
        '[]'::jsonb
    )
    into v_result
    from agg a
    join latest_names ln on ln.customer_key = a.customer_key
    join variants v on v.customer_key = a.customer_key;

    return v_result;
end;
$$;

-- ── 2. Full compiled per-customer ledger (Unpaid / Paid / Voided / items) ───
create or replace function public.owner_customer_ledger(p_customer_key text)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_key text := lower(btrim(coalesce(p_customer_key, '')));
    v_display_name text;
    v_variants jsonb;
    v_summary jsonb;
    v_transactions jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if v_key = '' then
        raise exception 'customer_key_required';
    end if;

    select btrim(t.customer_name)
    into v_display_name
    from public.transactions t
    where lower(btrim(coalesce(t.customer_name, ''))) = v_key
    order by t."timestamp" desc, t.id desc
    limit 1;

    if v_display_name is null then
        return jsonb_build_object(
            'customer_key', v_key,
            'display_name', p_customer_key,
            'name_variants', '[]'::jsonb,
            'summary', jsonb_build_object(
                'unpaid_total', 0,
                'unpaid_count', 0,
                'paid_total', 0,
                'paid_count', 0,
                'settled_utang_total', 0,
                'settled_utang_count', 0,
                'voided_total', 0,
                'voided_count', 0,
                'oldest_unpaid_ms', null,
                'last_payment_ms', null,
                'last_settled_utang_ms', null
            ),
            'transactions', '[]'::jsonb
        );
    end if;

    select coalesce(jsonb_agg(distinct btrim(t.customer_name) order by btrim(t.customer_name)), '[]'::jsonb)
    into v_variants
    from public.transactions t
    where lower(btrim(coalesce(t.customer_name, ''))) = v_key;

    select jsonb_build_object(
        'unpaid_total', coalesce(sum(t.total_amount) filter (where t.status = 'UNPAID'), 0)::numeric,
        'unpaid_count', count(*) filter (where t.status = 'UNPAID'),
        'paid_total', coalesce(sum(t.total_amount) filter (where t.status = 'PAID'), 0)::numeric,
        'paid_count', count(*) filter (where t.status = 'PAID'),
        'settled_utang_total', coalesce(
            sum(t.total_amount) filter (where t.status = 'PAID' and t.settled_timestamp is not null),
            0
        )::numeric,
        'settled_utang_count', count(*) filter (where t.status = 'PAID' and t.settled_timestamp is not null),
        'voided_total', coalesce(sum(t.total_amount) filter (where t.status = 'VOIDED'), 0)::numeric,
        'voided_count', count(*) filter (where t.status = 'VOIDED'),
        'oldest_unpaid_ms', min(t."timestamp") filter (where t.status = 'UNPAID'),
        'last_payment_ms', max(coalesce(t.settled_timestamp, t."timestamp")) filter (where t.status = 'PAID'),
        'last_settled_utang_ms', max(t.settled_timestamp) filter (
            where t.status = 'PAID' and t.settled_timestamp is not null
        )
    )
    into v_summary
    from public.transactions t
    where lower(btrim(coalesce(t.customer_name, ''))) = v_key;

    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'id', t.id,
                'customer_name', t.customer_name,
                'status', t.status,
                'timestamp', t."timestamp",
                'settled_timestamp', t.settled_timestamp,
                'is_settled_utang', (t.status = 'PAID' and t.settled_timestamp is not null),
                'subtotal', t.subtotal,
                'tax', t.tax,
                'discount', t.discount,
                'total_amount', t.total_amount,
                'cashier_name', p.display_name,
                'items', coalesce((
                    select jsonb_agg(
                        jsonb_build_object(
                            'id', ti.id,
                            'product_id', ti.product_id,
                            'product_name', ti.product_name,
                            'variation_name', ti.variation_name,
                            'price', ti.price,
                            'quantity', ti.quantity,
                            'multiplier', ti.multiplier
                        )
                        order by ti.id asc
                    )
                    from public.transaction_items ti
                    where ti.transaction_id = t.id
                ), '[]'::jsonb)
            )
            order by t."timestamp" desc, t.id desc
        ),
        '[]'::jsonb
    )
    into v_transactions
    from public.transactions t
    left join public.profiles p on p.id = t.created_by
    where lower(btrim(coalesce(t.customer_name, ''))) = v_key;

    return jsonb_build_object(
        'customer_key', v_key,
        'display_name', v_display_name,
        'name_variants', v_variants,
        'summary', v_summary,
        'transactions', v_transactions
    );
end;
$$;

-- ── 3. Server-paginated transactions inspector (full dataset) ───────────────
create or replace function public.owner_transactions_page(
    p_start_ms bigint default null,
    p_end_ms bigint default null,
    p_status text default null,
    p_search text default null,
    p_limit integer default 50,
    p_offset integer default 0
)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_limit integer := least(greatest(coalesce(p_limit, 50), 1), 200);
    v_offset integer := greatest(coalesce(p_offset, 0), 0);
    v_status text := nullif(upper(btrim(coalesce(p_status, ''))), '');
    v_raw_search text := nullif(lower(btrim(coalesce(p_search, ''))), '');
    v_search text := case
        when v_raw_search is null then null
        else '%' || replace(replace(replace(v_raw_search, E'\\', E'\\\\'), '%', E'\\%'), '_', E'\\_') || '%'
    end;
    v_total_count bigint;
    v_total_sales numeric;
    v_rows jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if v_status is not null and v_status not in ('PAID', 'UNPAID', 'VOIDED') then
        raise exception 'invalid_sale_status';
    end if;
    if p_start_ms is not null and p_end_ms is not null and p_end_ms < p_start_ms then
        raise exception 'invalid_date_range';
    end if;

    with filtered as (
        select t.*
        from public.transactions t
        where (p_start_ms is null or t."timestamp" >= p_start_ms)
          and (p_end_ms is null or t."timestamp" <= p_end_ms)
          and (v_status is null or t.status = v_status)
          and (
              v_search is null
              or lower(coalesce(t.customer_name, '')) like v_search escape E'\\'
              or t.id::text like v_search escape E'\\'
              or exists (
                  select 1
                  from public.transaction_items ti
                  where ti.transaction_id = t.id
                    and (
                        lower(ti.product_name) like v_search escape E'\\'
                        or lower(ti.variation_name) like v_search escape E'\\'
                    )
              )
          )
    )
    select
        count(*),
        coalesce(sum(f.total_amount) filter (where f.status <> 'VOIDED'), 0)::numeric
    into v_total_count, v_total_sales
    from filtered f;

    with filtered as (
        select t.*
        from public.transactions t
        where (p_start_ms is null or t."timestamp" >= p_start_ms)
          and (p_end_ms is null or t."timestamp" <= p_end_ms)
          and (v_status is null or t.status = v_status)
          and (
              v_search is null
              or lower(coalesce(t.customer_name, '')) like v_search escape E'\\'
              or t.id::text like v_search escape E'\\'
              or exists (
                  select 1
                  from public.transaction_items ti
                  where ti.transaction_id = t.id
                    and (
                        lower(ti.product_name) like v_search escape E'\\'
                        or lower(ti.variation_name) like v_search escape E'\\'
                    )
              )
          )
        order by t."timestamp" desc, t.id desc
        limit v_limit offset v_offset
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'id', f.id,
                'customer_name', f.customer_name,
                'status', f.status,
                'timestamp', f."timestamp",
                'settled_timestamp', f.settled_timestamp,
                'is_settled_utang', (f.status = 'PAID' and f.settled_timestamp is not null),
                'subtotal', f.subtotal,
                'tax', f.tax,
                'discount', f.discount,
                'total_amount', f.total_amount,
                'cashier_name', p.display_name,
                'items', coalesce((
                    select jsonb_agg(
                        jsonb_build_object(
                            'id', ti.id,
                            'product_id', ti.product_id,
                            'product_name', ti.product_name,
                            'variation_name', ti.variation_name,
                            'price', ti.price,
                            'quantity', ti.quantity,
                            'multiplier', ti.multiplier
                        )
                        order by ti.id asc
                    )
                    from public.transaction_items ti
                    where ti.transaction_id = f.id
                ), '[]'::jsonb)
            )
            order by f."timestamp" desc, f.id desc
        ),
        '[]'::jsonb
    )
    into v_rows
    from filtered f
    left join public.profiles p on p.id = f.created_by;

    return jsonb_build_object(
        'total_count', coalesce(v_total_count, 0),
        'total_amount_non_voided', coalesce(v_total_sales, 0),
        'limit', v_limit,
        'offset', v_offset,
        'rows', v_rows
    );
end;
$$;

-- ── 4. Grouped family borrow summary ────────────────────────────────────────
create or replace function public.owner_borrow_summary()
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_result jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    with normalized as (
        select
            lower(btrim(b.borrower_name)) as borrower_key,
            btrim(b.borrower_name) as clean_name,
            b.id,
            b.amount,
            b."timestamp",
            b.returned_timestamp
        from public.borrows b
    ),
    latest_names as (
        select distinct on (n.borrower_key)
            n.borrower_key,
            n.clean_name as display_name
        from normalized n
        order by n.borrower_key, n."timestamp" desc, n.id desc
    ),
    agg as (
        select
            n.borrower_key,
            coalesce(sum(n.amount) filter (where n.returned_timestamp is null), 0)::numeric as outstanding_total,
            count(*) filter (where n.returned_timestamp is null) as outstanding_count,
            coalesce(sum(n.amount) filter (where n.returned_timestamp is not null), 0)::numeric as returned_total,
            count(*) filter (where n.returned_timestamp is not null) as returned_count,
            min(n."timestamp") filter (where n.returned_timestamp is null) as oldest_outstanding_ms,
            max(greatest(n."timestamp", coalesce(n.returned_timestamp, n."timestamp"))) as last_activity_ms
        from normalized n
        group by n.borrower_key
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'borrower_key', a.borrower_key,
                'display_name', ln.display_name,
                'outstanding_total', a.outstanding_total,
                'outstanding_count', a.outstanding_count,
                'returned_total', a.returned_total,
                'returned_count', a.returned_count,
                'oldest_outstanding_ms', a.oldest_outstanding_ms,
                'last_activity_ms', a.last_activity_ms
            )
            order by
                (a.outstanding_count > 0) desc,
                a.outstanding_total desc,
                a.oldest_outstanding_ms asc nulls last,
                a.last_activity_ms desc
        ),
        '[]'::jsonb
    )
    into v_result
    from agg a
    join latest_names ln on ln.borrower_key = a.borrower_key;

    return v_result;
end;
$$;

-- ── Function privileges ─────────────────────────────────────────────────────
revoke all on function public.owner_utang_customers() from public, anon;
revoke all on function public.owner_customer_ledger(text) from public, anon;
revoke all on function public.owner_transactions_page(bigint, bigint, text, text, integer, integer) from public, anon;
revoke all on function public.owner_borrow_summary() from public, anon;

grant execute on function public.owner_utang_customers() to authenticated;
grant execute on function public.owner_customer_ledger(text) to authenticated;
grant execute on function public.owner_transactions_page(bigint, bigint, text, text, integer, integer) to authenticated;
grant execute on function public.owner_borrow_summary() to authenticated;

-- Make the new RPCs visible to PostgREST immediately.
notify pgrst, 'reload schema';
