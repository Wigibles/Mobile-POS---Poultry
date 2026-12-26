-- AlynPOS owner web portal — quick consistency & index fixes
-- =============================================================================
-- Additive, non-destructive migration addressing:
--   1. Case-insensitive customer counting parity between owner_dashboard() and
--      owner_utang_customers(), plus an "Unnamed / Legacy" bucket for any
--      legacy UNPAID row missing a customer_name so Overview and Utang totals
--      always agree.
--   2. Missing query indexes for case-insensitive customer lookups, settled
--      utang / cash-collection timestamps, and unpaid aging scans.
--
-- Security:
--   * All functions remain SECURITY DEFINER, search_path = public, pg_temp,
--     check public.is_admin(), revoke EXECUTE from PUBLIC/anon, and grant
--     EXECUTE to authenticated only.
-- =============================================================================

-- ── 1. Indexes for Utang & Analytics queries ────────────────────────────────
create index if not exists transactions_customer_lower_idx
    on public.transactions (lower(btrim(coalesce(customer_name, ''))));

create index if not exists transactions_settled_timestamp_idx
    on public.transactions (settled_timestamp desc)
    where settled_timestamp is not null;

create index if not exists transactions_unpaid_timestamp_idx
    on public.transactions ("timestamp" asc)
    where status = 'UNPAID';

-- ── 2. owner_dashboard: align unpaid customer count with Utang grouping ─────
create or replace function public.owner_dashboard(
    p_start_ms bigint,
    p_end_ms bigint
)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_start_local timestamp;
    v_end_local timestamp;
    v_duration_ms bigint;
    v_granularity text;
    v_step interval;
    v_first_bucket timestamp;
    v_last_bucket timestamp;
    v_overview jsonb;
    v_series jsonb;
    v_top_products jsonb;
    v_categories jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if p_start_ms is null
        or p_end_ms is null
        or p_start_ms < 0
        or p_end_ms < p_start_ms then
        raise exception 'invalid_date_range';
    end if;

    v_duration_ms := p_end_ms - p_start_ms;
    if v_duration_ms <= 31::bigint * 86400000 then
        v_granularity := 'day';
    elsif v_duration_ms <= 180::bigint * 86400000 then
        v_granularity := 'week';
    else
        v_granularity := 'month';
    end if;

    v_step := case v_granularity
        when 'day' then interval '1 day'
        when 'week' then interval '7 days'
        else interval '1 month'
    end;

    v_start_local := to_timestamp(p_start_ms::double precision / 1000.0)
        at time zone 'Asia/Manila';
    v_end_local := to_timestamp(p_end_ms::double precision / 1000.0)
        at time zone 'Asia/Manila';
    v_first_bucket := date_trunc(v_granularity, v_start_local);
    v_last_bucket := date_trunc(v_granularity, v_end_local);

    with period_tx as (
        select t.status, t.total_amount
        from public.transactions t
        where t."timestamp" between p_start_ms and p_end_ms
    ),
    sales as (
        select
            coalesce(sum(total_amount) filter (where status <> 'VOIDED'), 0)::numeric as total_sales,
            coalesce(sum(total_amount) filter (where status = 'PAID'), 0)::numeric as paid_sales,
            coalesce(sum(total_amount) filter (where status = 'UNPAID'), 0)::numeric as unpaid_sales,
            coalesce(sum(total_amount) filter (where status = 'VOIDED'), 0)::numeric as voided_amount,
            count(*) filter (where status <> 'VOIDED') as sales_count,
            count(*) filter (where status = 'PAID') as paid_count,
            count(*) filter (where status = 'UNPAID') as unpaid_count,
            count(*) filter (where status = 'VOIDED') as voided_count,
            coalesce(
                round(
                    coalesce(sum(total_amount) filter (where status <> 'VOIDED'), 0)
                    / nullif(count(*) filter (where status <> 'VOIDED'), 0),
                    2
                ),
                0
            )::numeric as average_sale
        from period_tx
    ),
    costs as (
        select
            (
                select coalesce(sum(o.amount), 0)::numeric
                from public.operational_expenses o
                where o."timestamp" between p_start_ms and p_end_ms
            ) as store_expenses,
            (
                select coalesce(sum(c.amount), 0)::numeric
                from public.cash_outs c
                where c."timestamp" between p_start_ms and p_end_ms
            ) as employee_cash_outs,
            (
                select coalesce(sum(b.amount), 0)::numeric
                from public.borrows b
                where b."timestamp" between p_start_ms and p_end_ms
            ) as borrows_new_total
    ),
    utang as (
        select
            coalesce(sum(t.total_amount), 0)::numeric as outstanding_utang_total,
            count(*) as outstanding_utang_count,
            count(distinct case
                when btrim(coalesce(t.customer_name, '')) = '' then '__unnamed__'
                else lower(btrim(t.customer_name))
            end) as outstanding_utang_customers
        from public.transactions t
        where t.status = 'UNPAID'
    ),
    borrows as (
        select
            coalesce(sum(b.amount) filter (where b.returned_timestamp is null), 0)::numeric as borrows_outstanding_total,
            count(*) filter (where b.returned_timestamp is null) as borrows_outstanding_count
        from public.borrows b
    )
    select jsonb_build_object(
        'total_sales', s.total_sales,
        'paid_sales', s.paid_sales,
        'unpaid_sales', s.unpaid_sales,
        'voided_amount', s.voided_amount,
        'sales_count', s.sales_count,
        'paid_count', s.paid_count,
        'unpaid_count', s.unpaid_count,
        'voided_count', s.voided_count,
        'average_sale', s.average_sale,
        'store_expenses', c.store_expenses,
        'employee_cash_outs', c.employee_cash_outs,
        'operating_outflow', c.store_expenses + c.employee_cash_outs,
        'operating_balance', round(s.total_sales - c.store_expenses - c.employee_cash_outs, 2),
        'operating_margin_pct', case
            when s.total_sales > 0 then
                round((s.total_sales - c.store_expenses - c.employee_cash_outs) / s.total_sales * 100, 2)
            else 0
        end,
        'outstanding_utang_total', u.outstanding_utang_total,
        'outstanding_utang_count', u.outstanding_utang_count,
        'outstanding_utang_customers', u.outstanding_utang_customers,
        'borrows_outstanding_total', bw.borrows_outstanding_total,
        'borrows_outstanding_count', bw.borrows_outstanding_count,
        'borrows_new_total', c.borrows_new_total
    )
    into v_overview
    from sales s
    cross join costs c
    cross join utang u
    cross join borrows bw;

    with bucket_series as (
        select generate_series(v_first_bucket, v_last_bucket, v_step) as bucket
    ),
    tx as (
        select
            date_trunc(
                v_granularity,
                to_timestamp(t."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            t.status,
            t.total_amount
        from public.transactions t
        where t."timestamp" between p_start_ms and p_end_ms
    ),
    tx_agg as (
        select
            bucket,
            coalesce(sum(total_amount) filter (where status <> 'VOIDED'), 0) as total_sales,
            coalesce(sum(total_amount) filter (where status = 'PAID'), 0) as paid_sales,
            coalesce(sum(total_amount) filter (where status = 'UNPAID'), 0) as unpaid_sales
        from tx
        group by bucket
    ),
    store_agg as (
        select
            date_trunc(
                v_granularity,
                to_timestamp(o."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            sum(o.amount) as store_expenses
        from public.operational_expenses o
        where o."timestamp" between p_start_ms and p_end_ms
        group by 1
    ),
    cash_agg as (
        select
            date_trunc(
                v_granularity,
                to_timestamp(c."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            sum(c.amount) as employee_cash_outs
        from public.cash_outs c
        where c."timestamp" between p_start_ms and p_end_ms
        group by 1
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'bucket_start_ms',
                    (extract(epoch from (b.bucket at time zone 'Asia/Manila')) * 1000)::bigint,
                'total_sales', coalesce(tx_agg.total_sales, 0),
                'paid_sales', coalesce(tx_agg.paid_sales, 0),
                'unpaid_sales', coalesce(tx_agg.unpaid_sales, 0),
                'store_expenses', coalesce(store_agg.store_expenses, 0),
                'employee_cash_outs', coalesce(cash_agg.employee_cash_outs, 0)
            )
            order by b.bucket
        ),
        '[]'::jsonb
    )
    into v_series
    from bucket_series b
    left join tx_agg on tx_agg.bucket = b.bucket
    left join store_agg on store_agg.bucket = b.bucket
    left join cash_agg on cash_agg.bucket = b.bucket;

    with sold as (
        select
            ti.product_id,
            ti.product_name as snapshot_name,
            ti.price,
            ti.quantity,
            ti.transaction_id,
            p.name as current_name,
            p.category as current_category
        from public.transaction_items ti
        join public.transactions t on t.id = ti.transaction_id
        left join public.products p on p.id = ti.product_id
        where t."timestamp" between p_start_ms and p_end_ms
          and t.status in ('PAID', 'UNPAID')
    ),
    ranked as (
        select
            sold.product_id,
            coalesce(max(sold.current_name), max(sold.snapshot_name)) as product_name,
            coalesce(max(sold.current_category), 'Uncategorized') as category,
            round((sum(sold.price * sold.quantity))::numeric, 2) as sales,
            round((sum(sold.quantity))::numeric, 3) as quantity,
            count(distinct sold.transaction_id) as orders
        from sold
        group by sold.product_id
        order by sales desc, product_name asc
        limit 10
    )
    select coalesce(
        jsonb_agg(to_jsonb(ranked) order by ranked.sales desc, ranked.product_name asc),
        '[]'::jsonb
    )
    into v_top_products
    from ranked;

    with sold as (
        select
            ti.product_id,
            ti.price,
            ti.quantity,
            ti.transaction_id,
            p.category as current_category
        from public.transaction_items ti
        join public.transactions t on t.id = ti.transaction_id
        left join public.products p on p.id = ti.product_id
        where t."timestamp" between p_start_ms and p_end_ms
          and t.status in ('PAID', 'UNPAID')
    ),
    by_category as (
        select
            coalesce(sold.current_category, 'Uncategorized') as category,
            round((sum(sold.price * sold.quantity))::numeric, 2) as sales,
            round((sum(sold.quantity))::numeric, 3) as quantity,
            count(distinct sold.transaction_id) as orders,
            count(distinct sold.product_id) as products
        from sold
        group by coalesce(sold.current_category, 'Uncategorized')
        order by sales desc, category asc
    )
    select coalesce(
        jsonb_agg(to_jsonb(by_category) order by by_category.sales desc, by_category.category asc),
        '[]'::jsonb
    )
    into v_categories
    from by_category;

    return jsonb_build_object(
        'as_of_ms', (extract(epoch from now()) * 1000)::bigint,
        'range', jsonb_build_object(
            'start_ms', p_start_ms,
            'end_ms', p_end_ms,
            'granularity', v_granularity,
            'timezone', 'Asia/Manila'
        ),
        'overview', v_overview,
        'series', v_series,
        'top_products', v_top_products,
        'categories', v_categories
    );
end;
$$;

-- ── 3. owner_utang_customers: include blank-name UNPAID rows safely ─────────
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
            case
                when btrim(coalesce(t.customer_name, '')) = '' then '__unnamed__'
                else lower(btrim(t.customer_name))
            end as customer_key,
            case
                when btrim(coalesce(t.customer_name, '')) = '' then 'Unnamed / Legacy'
                else btrim(t.customer_name)
            end as clean_name,
            t.id,
            t.status,
            t.total_amount,
            t."timestamp",
            t.settled_timestamp
        from public.transactions t
        where btrim(coalesce(t.customer_name, '')) <> ''
           or t.status = 'UNPAID'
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

-- ── 4. owner_customer_ledger: support __unnamed__ legacy UNPAID bucket ──────
create or replace function public.owner_customer_ledger(p_customer_key text)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_key text := lower(btrim(coalesce(p_customer_key, '')));
    v_is_unnamed boolean := (v_key = '__unnamed__');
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

    if v_is_unnamed then
        v_display_name := 'Unnamed / Legacy';
        v_variants := '["Unnamed / Legacy"]'::jsonb;
    else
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
    end if;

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
    where (v_is_unnamed and btrim(coalesce(t.customer_name, '')) = '' and t.status = 'UNPAID')
       or (not v_is_unnamed and lower(btrim(coalesce(t.customer_name, ''))) = v_key);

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
    where (v_is_unnamed and btrim(coalesce(t.customer_name, '')) = '' and t.status = 'UNPAID')
       or (not v_is_unnamed and lower(btrim(coalesce(t.customer_name, ''))) = v_key);

    return jsonb_build_object(
        'customer_key', v_key,
        'display_name', v_display_name,
        'name_variants', v_variants,
        'summary', v_summary,
        'transactions', v_transactions
    );
end;
$$;

-- ── Function privileges ─────────────────────────────────────────────────────
revoke all on function public.owner_dashboard(bigint, bigint) from public, anon;
revoke all on function public.owner_utang_customers() from public, anon;
revoke all on function public.owner_customer_ledger(text) from public, anon;

grant execute on function public.owner_dashboard(bigint, bigint) to authenticated;
grant execute on function public.owner_utang_customers() to authenticated;
grant execute on function public.owner_customer_ledger(text) to authenticated;

notify pgrst, 'reload schema';
