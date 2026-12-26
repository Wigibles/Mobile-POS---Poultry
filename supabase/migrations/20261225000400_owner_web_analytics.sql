-- AlynPOS owner web portal — admin-only read models
-- =============================================================================
-- The Android app reads a bounded recent window (newest 3,000 transactions) so
-- its reports stay fast on a phone. The owner portal must be able to aggregate
-- the full dataset, so it uses these SECURITY DEFINER read-only RPCs instead of
-- downloading raw rows into the browser.
--
-- Security:
--   * Every function re-checks public.is_admin().
--   * EXECUTE is revoked from PUBLIC/anon and granted only to authenticated.
--   * The functions only SELECT; they never mutate business data.
--
-- Definitions:
--   * Ranges are inclusive epoch-millisecond bounds. All calendar grouping uses
--     Asia/Manila (UTC+8, no DST), matching the Android app.
--   * "Sales" means non-VOIDED transactions dated by their sale timestamp.
--     Paid / unpaid sales are a status subset of that same set. This is NOT a
--     cash-collections report: marking an old sale paid does not move its sale
--     timestamp. Mobile reporting uses the same recorded-sale basis.
--   * Operating outflow = store operational expenses + employee cash-outs.
--     Operating balance = recorded sales - operating outflow. Like the mobile
--     Operational report, it counts unpaid sales as sales, excludes family
--     borrows, and is not a full accounting profit (no cost of goods).
--   * Outstanding utang and outstanding borrows are current all-time balances,
--     not limited to the selected range.
--   * Product/category revenue is the sum of line item price * quantity from
--     non-VOIDED sales. The current product name/category is used when the
--     product still exists; otherwise its saved item snapshot/Uncategorized.
-- =============================================================================

-- Earliest/latest activity across the sales-and-ledger timestamps. The web
-- portal uses earliest_ms to turn "All time" into an explicit date range.
create or replace function public.owner_activity_bounds()
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_earliest bigint;
    v_latest bigint;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    select min(e.ts), max(e.ts)
    into v_earliest, v_latest
    from (
        select t."timestamp" as ts from public.transactions t
        union all
        select c."timestamp" from public.cash_outs c
        union all
        select b."timestamp" from public.borrows b
        union all
        select o."timestamp" from public.operational_expenses o
    ) e;

    return jsonb_build_object(
        'earliest_ms', v_earliest,
        'latest_ms', v_latest
    );
end;
$$;

-- One owner dashboard snapshot for an inclusive date range.
-- Buckets are daily for <= 31 days, weekly for <= 180 days, otherwise monthly.
-- Empty buckets are returned as zeroes so charts do not imply gaps in trade.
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

    -- Headline figures for the selected period plus current all-time balances.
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
            count(distinct nullif(btrim(coalesce(t.customer_name, '')), '')) as outstanding_utang_customers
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

    -- Time series bucketed in shop-local time; every bucket is present.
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

    -- Top 10 products by line-item sales in the period.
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

    -- Current-category revenue breakdown for the period.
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

-- Function privileges: signed-in users can reach the functions, but each
-- function immediately rejects everyone except public.profiles.role = admin.
revoke all on function public.owner_activity_bounds() from public, anon;
revoke all on function public.owner_dashboard(bigint, bigint) from public, anon;
grant execute on function public.owner_activity_bounds() to authenticated;
grant execute on function public.owner_dashboard(bigint, bigint) to authenticated;

-- Make the new RPCs visible to PostgREST immediately after this migration.
notify pgrst, 'reload schema';
